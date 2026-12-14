#include <jni.h>
#include <stdint.h>
#include <string.h>
#include <libavcodec/avcodec.h>
#include <libavutil/mem.h>
#include <libswscale/swscale.h>

static void fail(JNIEnv *env, const char *message) {
    if (!(*env)->ExceptionCheck(env))
        (*env)->ThrowNew(env, (*env)->FindClass(env, "java/io/IOException"), message);
}

JNIEXPORT jlong JNICALL Java_com_moperator_media_FloatAac_open(JNIEnv *env, jobject self, jbyteArray config) {
    AVCodecContext *ctx = avcodec_alloc_context3(avcodec_find_decoder(AV_CODEC_ID_AAC));
    if (!ctx) { fail(env, "Cannot allocate AAC decoder"); return 0; }
    int size = (*env)->GetArrayLength(env, config);
    if (size <= 0 || size > 65536) { fail(env, "Invalid AAC configuration"); goto error; }
    ctx->extradata = av_mallocz(size + AV_INPUT_BUFFER_PADDING_SIZE);
    if (!ctx->extradata) { fail(env, "Cannot allocate AAC configuration"); goto error; }
    ctx->extradata_size = size;
    (*env)->GetByteArrayRegion(env, config, 0, size, (jbyte *)ctx->extradata);
    if ((*env)->ExceptionCheck(env)) goto error;
    if (avcodec_open2(ctx, NULL, NULL) < 0) { fail(env, "Cannot open AAC decoder"); goto error; }
    return (jlong)(intptr_t)ctx;
error:
    avcodec_free_context(&ctx);
    return 0;
}

JNIEXPORT jfloatArray JNICALL Java_com_moperator_media_FloatAac_decode(JNIEnv *env, jobject self, jlong handle, jbyteArray data) {
    AVCodecContext *ctx = (AVCodecContext *)(intptr_t)handle;
    AVPacket *packet = NULL;
    AVFrame *frame = av_frame_alloc();
    float *samples = NULL;
    int count = 0, status;
    jfloatArray result = NULL;
    if (!ctx || !frame) { fail(env, "Invalid AAC decoder"); goto done; }
    if (data) {
        int size = (*env)->GetArrayLength(env, data);
        if (size <= 0 || size > 1048576) { fail(env, "Invalid AAC packet"); goto done; }
        packet = av_packet_alloc();
        if (!packet || av_new_packet(packet, size) < 0) { fail(env, "Cannot allocate AAC packet"); goto done; }
        (*env)->GetByteArrayRegion(env, data, 0, size, (jbyte *)packet->data);
        if ((*env)->ExceptionCheck(env)) goto done;
    }
    if (avcodec_send_packet(ctx, packet) < 0) { fail(env, "Invalid AAC packet data"); goto done; }
    while ((status = avcodec_receive_frame(ctx, frame)) >= 0) {
        int channels = frame->ch_layout.nb_channels;
        if (frame->format != AV_SAMPLE_FMT_FLTP || channels < 1 || channels > 64 ||
            frame->nb_samples < 0 || frame->nb_samples > 32768 || count > 1048576 - frame->nb_samples * channels ||
            frame->sample_rate < 1 || frame->sample_rate > 192000) {
            fail(env, "Unsupported AAC output format"); goto done;
        }
        float *grown = av_realloc_array(samples, count + frame->nb_samples * channels, sizeof(float));
        if (!grown) { fail(env, "Cannot allocate AAC output"); goto done; }
        samples = grown;
        for (int i = 0; i < frame->nb_samples; i++) {
            for (int ch = 0; ch < channels; ch++) samples[count++] = ((float *)frame->extended_data[ch])[i];
        }
        av_frame_unref(frame);
    }
    if (status != AVERROR(EAGAIN) && status != AVERROR_EOF) { fail(env, "Cannot decode AAC audio"); goto done; }
    result = (*env)->NewFloatArray(env, count);
    if (result && count) (*env)->SetFloatArrayRegion(env, result, 0, count, samples);
done:
    av_free(samples);
    av_frame_free(&frame);
    av_packet_free(&packet);
    return result;
}

JNIEXPORT jint JNICALL Java_com_moperator_media_FloatAac_sampleRate(JNIEnv *env, jobject self, jlong handle) {
    return ((AVCodecContext *)(intptr_t)handle)->sample_rate;
}

JNIEXPORT jint JNICALL Java_com_moperator_media_FloatAac_channels(JNIEnv *env, jobject self, jlong handle) {
    return ((AVCodecContext *)(intptr_t)handle)->ch_layout.nb_channels;
}

JNIEXPORT void JNICALL Java_com_moperator_media_FloatAac_close(JNIEnv *env, jobject self, jlong handle) {
    AVCodecContext *ctx = (AVCodecContext *)(intptr_t)handle;
    avcodec_free_context(&ctx);
}

JNIEXPORT void JNICALL Java_com_moperator_media_FloatAac_flush(JNIEnv *env, jobject self, jlong handle) {
    avcodec_flush_buffers((AVCodecContext *)(intptr_t)handle);
}

typedef struct {
    AVCodecContext *codec;
    AVFrame *frame, *yuv;
    AVPacket *packet;
    struct SwsContext *scale, *normalize;
    uint8_t *pixels;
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
    av_free(d->pixels);
    av_free(d);
}

JNIEXPORT jlong JNICALL Java_com_moperator_media_VideoDecoder_open(JNIEnv *env, jobject self, jbyteArray config, jint width, jint height) {
    if (!config || width < 1 || height < 1 || width > 16384 || height > 16384 || (int64_t)width * height > 16777216) {
        fail(env, "Invalid video dimensions"); return 0;
    }
    int n = (*env)->GetArrayLength(env, config);
    if (n < 1 || n > 1048576) { fail(env, "Invalid video configuration"); return 0; }
    Decoder *d = av_mallocz(sizeof(*d));
    if (!d) { fail(env, "Cannot allocate video decoder"); return 0; }
    const AVCodec *codec = avcodec_find_decoder(AV_CODEC_ID_H264);
    d->codec = avcodec_alloc_context3(codec);
    d->frame = av_frame_alloc();
    d->yuv = av_frame_alloc();
    d->packet = av_packet_alloc();
    d->pixels = av_mallocz((size_t)width * height * 4 + AV_INPUT_BUFFER_PADDING_SIZE);
    d->width = width; d->height = height;
    if (!codec || !d->codec || !d->frame || !d->yuv || !d->packet || !d->pixels) goto error;
    d->yuv->width = width; d->yuv->height = height; d->yuv->format = AV_PIX_FMT_YUV420P;
    if (av_frame_get_buffer(d->yuv, 32) < 0) goto error;
    d->scale = sws_getContext(width, height, AV_PIX_FMT_YUV420P, width, height, AV_PIX_FMT_BGRA, SWS_BILINEAR, NULL, NULL, NULL);
    if (!d->scale) goto error;
    d->codec->max_pixels = 8192LL * 8192;
    d->codec->pkt_timebase = (AVRational){1, 1000000};
    d->codec->extradata = av_mallocz(n + AV_INPUT_BUFFER_PADDING_SIZE);
    if (!d->codec->extradata) goto error;
    d->codec->extradata_size = n;
    (*env)->GetByteArrayRegion(env, config, 0, n, (jbyte *)d->codec->extradata);
    if ((*env)->ExceptionCheck(env) || avcodec_open2(d->codec, codec, NULL) < 0) goto error;
    return (jlong)(intptr_t)d;
error:
    dispose_decoder(d); fail(env, "Cannot open video decoder"); return 0;
}

JNIEXPORT void JNICALL Java_com_moperator_media_VideoDecoder_send(JNIEnv *env, jobject self, jlong handle, jobject packet, jint n, jlong time_us) {
    Decoder *d = (Decoder *)(intptr_t)handle;
    if (!d) { fail(env, "Invalid video decoder"); return; }
    int status;
    if (!packet) {
        if (n != 0) { fail(env, "Invalid video packet"); return; }
        status = avcodec_send_packet(d->codec, NULL);
    }
    else {
        const void *bytes = (*env)->GetDirectBufferAddress(env, packet);
        jlong capacity = (*env)->GetDirectBufferCapacity(env, packet);
        if (!bytes || n < 1 || n > 16777216 || capacity < n) { fail(env, "Invalid video packet"); return; }
        if (av_new_packet(d->packet, n) < 0) { fail(env, "Cannot allocate video packet"); return; }
        memcpy(d->packet->data, bytes, n);
        d->packet->pts = time_us;
        status = avcodec_send_packet(d->codec, d->packet);
        av_packet_unref(d->packet);
    }
    if (status < 0) fail(env, "Cannot decode video packet");
}

JNIEXPORT jboolean JNICALL Java_com_moperator_media_VideoDecoder_receive(JNIEnv *env, jobject self, jlong handle, jintArray pixels) {
    Decoder *d = (Decoder *)(intptr_t)handle;
    if (!d || !pixels || (*env)->GetArrayLength(env, pixels) != d->width * d->height) { fail(env, "Invalid decoded frame"); return JNI_FALSE; }
    int status = avcodec_receive_frame(d->codec, d->frame);
    if (status == AVERROR(EAGAIN) || status == AVERROR_EOF) return JNI_FALSE;
    if (status < 0) { fail(env, "Cannot decode video frame"); return JNI_FALSE; }
    // The imported video is resized in limited-range YUV before RGB conversion.
    d->normalize = sws_getCachedContext(d->normalize, d->frame->width, d->frame->height, d->frame->format,
        d->width, d->height, AV_PIX_FMT_YUV420P, SWS_BILINEAR, NULL, NULL, NULL);
    const int *matrix = sws_getCoefficients(SWS_CS_DEFAULT);
    if (!d->normalize || sws_setColorspaceDetails(d->normalize, matrix, d->frame->color_range == AVCOL_RANGE_JPEG,
            matrix, 0, 0, 1 << 16, 1 << 16) < 0 ||
        sws_scale(d->normalize, (const uint8_t *const *)d->frame->data, d->frame->linesize, 0, d->frame->height,
            d->yuv->data, d->yuv->linesize) != d->height) {
        fail(env, "Cannot normalize decoded frame"); return JNI_FALSE;
    }
    uint8_t *out[1] = {d->pixels};
    int stride[1] = {d->width * 4};
    if (sws_scale(d->scale, (const uint8_t *const *)d->yuv->data, d->yuv->linesize, 0, d->height, out, stride) != d->height) {
        fail(env, "Cannot convert decoded frame"); return JNI_FALSE;
    }
    (*env)->SetIntArrayRegion(env, pixels, 0, d->width * d->height, (jint *)d->pixels);
    return !(*env)->ExceptionCheck(env);
}

JNIEXPORT jlong JNICALL Java_com_moperator_media_VideoDecoder_timestamp(JNIEnv *env, jobject self, jlong handle) {
    Decoder *d = (Decoder *)(intptr_t)handle;
    if (!d) { fail(env, "Invalid video decoder"); return AV_NOPTS_VALUE; }
    return d->frame->best_effort_timestamp;
}

JNIEXPORT void JNICALL Java_com_moperator_media_VideoDecoder_close(JNIEnv *env, jobject self, jlong handle) {
    dispose_decoder((Decoder *)(intptr_t)handle);
}
