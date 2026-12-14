#include "mo_export.h"
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/channel_layout.h>
#include <libavutil/mem.h>
#include <libswscale/swscale.h>

/* Keep in step with ../bridge.c: the same codecs, settings and frame handling, without JNI. */

typedef struct {
    AVFormatContext *format;
    AVCodecContext *video, *audio;
    AVStream *vs, *as;
    AVFrame *vf, *af;
    struct SwsContext *scale;
    int width, height, pending;
    int64_t video_frames, audio_frames;
} Encoder;

static int encode(Encoder *e, AVCodecContext *codec, AVStream *stream, AVFrame *frame) {
    int status = avcodec_send_frame(codec, frame);
    if (status < 0) return status;
    AVPacket packet = {0};
    while ((status = avcodec_receive_packet(codec, &packet)) >= 0) {
        av_packet_rescale_ts(&packet, codec->time_base, stream->time_base);
        packet.stream_index = stream->index;
        status = av_interleaved_write_frame(e->format, &packet);
        av_packet_unref(&packet);
        if (status < 0) return status;
    }
    return status == AVERROR(EAGAIN) || status == AVERROR_EOF ? 0 : status;
}

static void dispose(Encoder *e) {
    if (!e) return;
    sws_freeContext(e->scale);
    av_frame_free(&e->vf);
    av_frame_free(&e->af);
    avcodec_free_context(&e->video);
    avcodec_free_context(&e->audio);
    if (e->format) {
        if (e->format->pb) avio_closep(&e->format->pb);
        avformat_free_context(e->format);
    }
    av_free(e);
}

void *mo_export_open(const char *file, int width, int height) {
    if (!file || width < 2 || height < 2 || width > 4096 || height > 4096 || (width | height) & 1) return NULL;
    Encoder *e = av_mallocz(sizeof(*e));
    if (!e) return NULL;
    int status = avformat_alloc_output_context2(&e->format, NULL, "mp4", file);
    if (status < 0 || !e->format) goto error;
    const AVCodec *vc = avcodec_find_encoder_by_name("libx264");
    const AVCodec *ac = avcodec_find_encoder(AV_CODEC_ID_AAC);
    e->vs = avformat_new_stream(e->format, NULL);
    e->as = avformat_new_stream(e->format, NULL);
    e->video = avcodec_alloc_context3(vc);
    e->audio = avcodec_alloc_context3(ac);
    e->vf = av_frame_alloc(); e->af = av_frame_alloc();
    if (!vc || !ac || !e->vs || !e->as || !e->video || !e->audio || !e->vf || !e->af) goto error;
    e->width = width; e->height = height;
    e->vs->id = 0; e->as->id = 1;
    e->video->width = width; e->video->height = height;
    e->video->pix_fmt = AV_PIX_FMT_YUV420P;
    e->video->time_base = e->vs->time_base = (AVRational){1, 30};
    e->video->gop_size = 30;
    e->audio->sample_fmt = AV_SAMPLE_FMT_FLTP;
    e->audio->sample_rate = 48000;
    e->audio->channel_layout = AV_CH_LAYOUT_STEREO;
    e->audio->channels = 2;
    e->audio->bit_rate = 192000;
    e->audio->time_base = e->as->time_base = (AVRational){1, 48000};
    if (e->format->oformat->flags & AVFMT_GLOBALHEADER) {
        e->video->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
        e->audio->flags |= AV_CODEC_FLAG_GLOBAL_HEADER;
    }
    if (avcodec_open2(e->video, vc, NULL) < 0 || avcodec_open2(e->audio, ac, NULL) < 0) goto error;
    e->vf->format = e->video->pix_fmt; e->vf->width = width; e->vf->height = height;
    e->af->format = e->audio->sample_fmt; e->af->channel_layout = e->audio->channel_layout;
    e->af->sample_rate = e->audio->sample_rate; e->af->nb_samples = e->audio->frame_size;
    if (e->af->nb_samples != 1024 || av_frame_get_buffer(e->vf, 32) < 0 || av_frame_get_buffer(e->af, 0) < 0) goto error;
    if (avcodec_parameters_from_context(e->vs->codecpar, e->video) < 0 || avcodec_parameters_from_context(e->as->codecpar, e->audio) < 0) goto error;
    e->scale = sws_getContext(width, height, AV_PIX_FMT_BGRA, width, height, AV_PIX_FMT_YUV420P, SWS_BICUBIC, NULL, NULL, NULL);
    if (!e->scale || avio_open(&e->format->pb, file, AVIO_FLAG_WRITE) < 0 || avformat_write_header(e->format, NULL) < 0) goto error;
    return e;
error:
    dispose(e);
    return NULL;
}

int mo_export_video(void *handle, const uint32_t *pixels) {
    Encoder *e = handle;
    if (!e || !pixels || av_frame_make_writable(e->vf) < 0) return -1;
    const uint8_t *data[1] = {(const uint8_t *)pixels};
    int stride[1] = {e->width * 4};
    if (sws_scale(e->scale, data, stride, 0, e->height, e->vf->data, e->vf->linesize) != e->height) return -1;
    e->vf->pts = e->video_frames++;
    return encode(e, e->video, e->vs, e->vf) < 0 ? -1 : 0;
}

int mo_export_audio(void *handle, const float *data, int frames) {
    Encoder *e = handle;
    if (!e || !data || frames < 0 || frames > 32768) return -1;
    int status = 0;
    for (int pos = 0; pos < frames;) {
        if (!e->pending && (status = av_frame_make_writable(e->af)) < 0) break;
        int n = FFMIN(frames - pos, e->af->nb_samples - e->pending);
        for (int ch = 0; ch < 2; ch++) for (int i = 0; i < n; i++)
            ((float *)e->af->data[ch])[e->pending + i] = data[(pos + i) * 2 + ch];
        e->pending += n; pos += n;
        if (e->pending == e->af->nb_samples) {
            e->af->pts = e->audio_frames;
            status = encode(e, e->audio, e->as, e->af);
            if (status < 0) break;
            e->audio_frames += e->af->nb_samples; e->pending = 0;
        }
    }
    return status < 0 ? -1 : 0;
}

int mo_export_close(void *handle, int finish) {
    Encoder *e = handle;
    if (!e) return 0;
    int status = 0;
    if (finish) {
        status = encode(e, e->video, e->vs, NULL);
        if (status >= 0) status = encode(e, e->audio, e->as, NULL);
        if (status >= 0) status = av_write_trailer(e->format);
    }
    dispose(e);
    return status < 0 ? -1 : 0;
}
