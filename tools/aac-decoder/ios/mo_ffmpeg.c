/* The decoding in ../bridge.c without JNI for iOS. */
#include "mo_ffmpeg.h"
#include <string.h>
#include <libavcodec/avcodec.h>
#include <libavutil/mem.h>
#include <libswscale/swscale.h>

void *mo_aac_open(const uint8_t *config, int size) {
    AVCodecContext *ctx = avcodec_alloc_context3(avcodec_find_decoder(AV_CODEC_ID_AAC));
    if (!ctx) return NULL;
    if (size <= 0 || size > 65536) goto error;
    ctx->extradata = av_mallocz(size + AV_INPUT_BUFFER_PADDING_SIZE);
    if (!ctx->extradata) goto error;
    ctx->extradata_size = size;
    memcpy(ctx->extradata, config, size);
    if (avcodec_open2(ctx, NULL, NULL) < 0) goto error;
    return ctx;
error:
    avcodec_free_context(&ctx);
    return NULL;
}

int mo_aac_decode(void *handle, const uint8_t *data, int size, float **out) {
    AVCodecContext *ctx = handle;
    AVPacket *packet = NULL;
    AVFrame *frame = av_frame_alloc();
    float *samples = NULL;
    int count = 0, status, result = -1;
    *out = NULL;
    if (!ctx || !frame) goto done;
    if (data) {
        if (size <= 0 || size > 1048576) goto done;
        packet = av_packet_alloc();
        if (!packet || av_new_packet(packet, size) < 0) goto done;
        memcpy(packet->data, data, size);
    }
    if (avcodec_send_packet(ctx, packet) < 0) goto done;
    while ((status = avcodec_receive_frame(ctx, frame)) >= 0) {
        int channels = frame->ch_layout.nb_channels;
        if (frame->format != AV_SAMPLE_FMT_FLTP || channels < 1 || channels > 64 ||
            frame->nb_samples < 0 || frame->nb_samples > 32768 || count > 1048576 - frame->nb_samples * channels ||
            frame->sample_rate < 1 || frame->sample_rate > 192000) goto done;
        float *grown = av_realloc_array(samples, count + frame->nb_samples * channels, sizeof(float));
        if (!grown) goto done;
        samples = grown;
        for (int i = 0; i < frame->nb_samples; i++)
            for (int ch = 0; ch < channels; ch++) samples[count++] = ((float *)frame->extended_data[ch])[i];
        av_frame_unref(frame);
    }
    if (status != AVERROR(EAGAIN) && status != AVERROR_EOF) goto done;
    *out = samples;
    samples = NULL;
    result = count;
done:
    av_free(samples);
    av_frame_free(&frame);
    av_packet_free(&packet);
    return result;
}

int mo_aac_sample_rate(void *handle) { return ((AVCodecContext *)handle)->sample_rate; }
int mo_aac_channels(void *handle) { return ((AVCodecContext *)handle)->ch_layout.nb_channels; }
void mo_aac_flush(void *handle) { avcodec_flush_buffers(handle); }
void mo_aac_close(void *handle) { AVCodecContext *ctx = handle; avcodec_free_context(&ctx); }
void mo_free(void *pointer) { av_free(pointer); }

typedef struct {
    AVCodecContext *codec;
    AVFrame *frame, *yuv;
    AVPacket *packet;
    struct SwsContext *scale, *normalize;
    int width, height;
} Decoder;

static void dispose_decoder(Decoder *d) {
    if (!d) return;
    avcodec_free_context(&d->codec);
    av_frame_free(&d->frame);
    av_frame_free(&d->yuv);
    av_packet_free(&d->packet);
    sws_freeContext(d->scale);
    sws_freeContext(d->normalize);
    av_free(d);
}

void *mo_video_open(const uint8_t *config, int n, int width, int height) {
    if (!config || width < 1 || height < 1 || width > 16384 || height > 16384 || (int64_t)width * height > 16777216) return NULL;
    if (n < 1 || n > 1048576) return NULL;
    Decoder *d = av_mallocz(sizeof(*d));
    if (!d) return NULL;
    const AVCodec *codec = avcodec_find_decoder(AV_CODEC_ID_H264);
    d->codec = avcodec_alloc_context3(codec);
    d->frame = av_frame_alloc();
    d->yuv = av_frame_alloc();
    d->packet = av_packet_alloc();
    d->width = width; d->height = height;
    if (!codec || !d->codec || !d->frame || !d->yuv || !d->packet) goto error;
    d->yuv->width = width; d->yuv->height = height; d->yuv->format = AV_PIX_FMT_YUV420P;
    if (av_frame_get_buffer(d->yuv, 32) < 0) goto error;
    d->scale = sws_getContext(width, height, AV_PIX_FMT_YUV420P, width, height, AV_PIX_FMT_BGRA, SWS_BILINEAR, NULL, NULL, NULL);
    if (!d->scale) goto error;
    d->codec->max_pixels = 8192LL * 8192;
    d->codec->pkt_timebase = (AVRational){1, 1000000};
    d->codec->extradata = av_mallocz(n + AV_INPUT_BUFFER_PADDING_SIZE);
    if (!d->codec->extradata) goto error;
    d->codec->extradata_size = n;
    memcpy(d->codec->extradata, config, n);
    if (avcodec_open2(d->codec, codec, NULL) < 0) goto error;
    return d;
error:
    dispose_decoder(d);
    return NULL;
}

int mo_video_send(void *handle, const uint8_t *bytes, int n, int64_t time_us) {
    Decoder *d = handle;
    if (!d) return -1;
    int status;
    if (!bytes) status = avcodec_send_packet(d->codec, NULL);
    else {
        if (n < 1 || n > 16777216) return -1;
        if (av_new_packet(d->packet, n) < 0) return -1;
        memcpy(d->packet->data, bytes, n);
        d->packet->pts = time_us;
        status = avcodec_send_packet(d->codec, d->packet);
        av_packet_unref(d->packet);
    }
    return status < 0 ? -1 : 0;
}

int mo_video_receive(void *handle, uint32_t *pixels) {
    Decoder *d = handle;
    if (!d || !pixels) return -1;
    int status = avcodec_receive_frame(d->codec, d->frame);
    if (status == AVERROR(EAGAIN) || status == AVERROR_EOF) return 0;
    if (status < 0) return -1;
    // The imported video is resized in limited-range YUV before RGB conversion.
    d->normalize = sws_getCachedContext(d->normalize, d->frame->width, d->frame->height, d->frame->format,
        d->width, d->height, AV_PIX_FMT_YUV420P, SWS_BILINEAR, NULL, NULL, NULL);
    const int *matrix = sws_getCoefficients(SWS_CS_DEFAULT);
    if (!d->normalize || sws_setColorspaceDetails(d->normalize, matrix, d->frame->color_range == AVCOL_RANGE_JPEG,
            matrix, 0, 0, 1 << 16, 1 << 16) < 0 ||
        sws_scale(d->normalize, (const uint8_t *const *)d->frame->data, d->frame->linesize, 0, d->frame->height,
            d->yuv->data, d->yuv->linesize) != d->height) return -1;
    uint8_t *out[1] = {(uint8_t *)pixels};
    int stride[1] = {d->width * 4};
    if (sws_scale(d->scale, (const uint8_t *const *)d->yuv->data, d->yuv->linesize, 0, d->height, out, stride) != d->height) return -1;
    return 1;
}

int64_t mo_video_timestamp(void *handle) { return ((Decoder *)handle)->frame->best_effort_timestamp; }
void mo_video_close(void *handle) { dispose_decoder(handle); }
