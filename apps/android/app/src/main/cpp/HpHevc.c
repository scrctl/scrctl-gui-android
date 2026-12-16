// Optional CPU decoder for the four-strip SDR layout. The caller owns this
// object on the compositor thread. Never move raw pixels through the JVM.
#include <android/native_window_jni.h>
#include <jni.h>
#include <libavcodec/avcodec.h>
#include <libswscale/swscale.h>
#include <stdlib.h>
#include <limits.h>

#define JNI(name) Java_org_scrctl_android_gui_session_HpSoftware_##name
enum { width = 3840, rows = 544, max_packet = 4 * 1024 * 1024 };
typedef struct {
    ANativeWindow *output;
    AVCodecContext *codec;
    AVFrame *picture;
    AVPacket *packet;
    SwsContext *convert;
} Decoder;

static void destroy(Decoder *d) {
    if (!d) return;
    sws_freeContext(d->convert);
    av_frame_free(&d->picture);
    av_packet_free(&d->packet);
    avcodec_free_context(&d->codec);
    if (d->output) ANativeWindow_release(d->output);
    free(d);
}

JNIEXPORT jlong JNICALL JNI(create)(JNIEnv *env, jobject self, jobject surface) {
    (void)self;
    const AVCodec *hevc = avcodec_find_decoder(AV_CODEC_ID_HEVC);
    if (!hevc) return 0;
    Decoder *d = calloc(1, sizeof(*d));
    if (!d) return 0;
    d->output = ANativeWindow_fromSurface(env, surface);
    d->codec = avcodec_alloc_context3(hevc);
    d->picture = av_frame_alloc();
    d->packet = av_packet_alloc();
    if (!d->codec || !d->picture || !d->packet || !d->output) goto fail;
    d->codec->max_pixels = width * 576; // include HEVC block alignment
    d->codec->thread_count = 4;
    d->codec->thread_type = FF_THREAD_SLICE;
    d->codec->flags |= AV_CODEC_FLAG_LOW_DELAY;
    if (avcodec_open2(d->codec, hevc, NULL) < 0 ||
        ANativeWindow_setBuffersGeometry(d->output, width, rows, WINDOW_FORMAT_RGBA_8888) < 0)
        goto fail;
    return (jlong)(intptr_t)d;
fail:
    destroy(d);
    return 0;
}

JNIEXPORT void JNICALL JNI(dispose)(JNIEnv *env, jobject self, jlong id) {
    (void)env;
    (void)self;
    destroy((Decoder *)(intptr_t)id);
}

JNIEXPORT jboolean JNICALL JNI(send)(JNIEnv *env, jobject self, jlong id,
                                     jbyteArray data, jlong pts) {
    (void)self;
    Decoder *d = (Decoder *)(intptr_t)id;
    jsize size = (*env)->GetArrayLength(env, data);
    if (!d || size <= 0 || size > max_packet + 3 * 65536) return JNI_FALSE;
    AVPacket *pkt = d->packet;
    if (av_new_packet(pkt, size) < 0) return JNI_FALSE;
    (*env)->GetByteArrayRegion(env, data, 0, size, (jbyte *)pkt->data);
    pkt->pts = pts;
    int ok = !(*env)->ExceptionCheck(env) && avcodec_send_packet(d->codec, pkt) >= 0;
    av_packet_unref(pkt);
    return ok;
}

// Zero means the queue is drained. Only positive presentation timestamps are
// accepted, so a delayed picture keeps its own strip and desktop association.
JNIEXPORT jlong JNICALL JNI(receive)(JNIEnv *env, jobject self, jlong id) {
    (void)env;
    (void)self;
    Decoder *d = (Decoder *)(intptr_t)id;
    if (!d) return -1;
    AVFrame *f = d->picture;
    int rc = avcodec_receive_frame(d->codec, f);
    if (rc == AVERROR(EAGAIN)) return 0;
    if (rc < 0 || f->width != width || f->height != rows || f->pts <= 0 ||
        (f->format != AV_PIX_FMT_YUV444P && f->format != AV_PIX_FMT_GBRP) ||
        f->decode_error_flags || (f->flags & AV_FRAME_FLAG_CORRUPT)) return -1;
    d->convert = sws_getCachedContext(d->convert, width, rows, f->format,
        width, rows, AV_PIX_FMT_RGBA, SWS_BILINEAR, NULL, NULL, NULL);
    if (!d->convert) return -1;
    if (f->format == AV_PIX_FMT_YUV444P) {
        const int *matrix = sws_getCoefficients(f->colorspace == AVCOL_SPC_BT709
            ? SWS_CS_ITU709 : SWS_CS_DEFAULT);
        if (sws_setColorspaceDetails(d->convert, matrix, f->color_range == AVCOL_RANGE_JPEG,
                matrix, 1, 0, 1 << 16, 1 << 16) < 0) return -1;
    }
    ANativeWindow_Buffer b;
    if (ANativeWindow_lock(d->output, &b, NULL) < 0) return -1;
    int result = -1;
    if (b.width == width && b.height == rows && b.format == WINDOW_FORMAT_RGBA_8888 &&
        b.stride >= width && b.stride <= INT_MAX / 4 && b.bits) {
        uint8_t *planes[4] = { b.bits };
        int strides[4] = { b.stride * 4 };
        result = sws_scale(d->convert, (const uint8_t *const *)f->data, f->linesize,
                           0, rows, planes, strides);
    }
    if (ANativeWindow_unlockAndPost(d->output) < 0 || result != rows) return -1;
    return f->pts;
}
