#include <jni.h>
#include <stdint.h>
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/channel_layout.h>
#include <libavutil/mem.h>
#include <libswscale/swscale.h>

typedef struct {
    AVFormatContext *format;
    AVCodecContext *video, *audio;
    AVStream *vs, *as;
    AVFrame *vf, *af;
    struct SwsContext *scale;
    int width, height, pending;
    int64_t video_frames, audio_frames;
} Encoder;

static void fail(JNIEnv *env, const char *message) {
    if (!(*env)->ExceptionCheck(env))
        (*env)->ThrowNew(env, (*env)->FindClass(env, "java/io/IOException"), message);
}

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

JNIEXPORT jlong JNICALL Java_com_moperator_export_NativeVideo_open(JNIEnv *env, jobject self, jstring path, jint width, jint height) {
    if (!path || width < 2 || height < 2 || width > 4096 || height > 4096 || (width | height) & 1) {
        fail(env, "Invalid export dimensions"); return 0;
    }
    Encoder *e = av_mallocz(sizeof(*e));
    const char *file = (*env)->GetStringUTFChars(env, path, NULL);
    if (!e || !file) { if (file) (*env)->ReleaseStringUTFChars(env, path, file); dispose(e); fail(env, "Cannot allocate video encoder"); return 0; }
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
    (*env)->ReleaseStringUTFChars(env, path, file);
    return (jlong)(intptr_t)e;
error:
    (*env)->ReleaseStringUTFChars(env, path, file);
    dispose(e); fail(env, "Cannot open video encoder"); return 0;
}

JNIEXPORT void JNICALL Java_com_moperator_export_NativeVideo_video(JNIEnv *env, jobject self, jlong handle, jintArray pixels) {
    Encoder *e = (Encoder *)(intptr_t)handle;
    if (!e || !pixels || (*env)->GetArrayLength(env, pixels) != e->width * e->height) { fail(env, "Invalid video frame"); return; }
    if (av_frame_make_writable(e->vf) < 0) { fail(env, "Cannot allocate video frame"); return; }
    jint *argb = (*env)->GetIntArrayElements(env, pixels, NULL);
    if (!argb) return;
    const uint8_t *data[1] = {(const uint8_t *)argb};
    int stride[1] = {e->width * 4};
    int status = sws_scale(e->scale, data, stride, 0, e->height, e->vf->data, e->vf->linesize);
    (*env)->ReleaseIntArrayElements(env, pixels, argb, JNI_ABORT);
    if (status != e->height) { fail(env, "Cannot convert video frame"); return; }
    e->vf->pts = e->video_frames++;
    if (encode(e, e->video, e->vs, e->vf) < 0) fail(env, "Cannot encode video frame");
}

JNIEXPORT void JNICALL Java_com_moperator_export_NativeVideo_audio(JNIEnv *env, jobject self, jlong handle, jfloatArray pcm, jint frames) {
    Encoder *e = (Encoder *)(intptr_t)handle;
    if (!e || !pcm || frames < 0 || frames > 32768 || (*env)->GetArrayLength(env, pcm) < frames * 2) { fail(env, "Invalid export audio"); return; }
    jfloat *data = (*env)->GetFloatArrayElements(env, pcm, NULL);
    if (!data) return;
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
    (*env)->ReleaseFloatArrayElements(env, pcm, data, JNI_ABORT);
    if (status < 0) fail(env, "Cannot encode export audio");
}

JNIEXPORT void JNICALL Java_com_moperator_export_NativeVideo_close(JNIEnv *env, jobject self, jlong handle, jboolean finish) {
    Encoder *e = (Encoder *)(intptr_t)handle;
    if (!e) return;
    int status = 0;
    if (finish) {
        status = encode(e, e->video, e->vs, NULL);
        if (status >= 0) status = encode(e, e->audio, e->as, NULL);
        if (status >= 0) status = av_write_trailer(e->format);
    }
    dispose(e);
    if (status < 0) fail(env, "Cannot finish video export");
}
