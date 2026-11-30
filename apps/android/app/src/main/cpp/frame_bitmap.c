#include <android/bitmap.h>
#include <jni.h>
#include <stdint.h>
#if defined(__aarch64__)
#include <arm_neon.h>
#endif

// RFB desktop pixels are opaque. Match Bitmap.setPixels for premultiplied
// ARGB_8888 as well, including translucent pixels in a partially seeded frame.
static inline uint8_t premultiply(uint8_t value, uint8_t alpha) {
    unsigned product = value * alpha + 128;
    return (product + (product >> 8)) >> 8;
}

JNIEXPORT jboolean JNICALL
Java_org_scrctl_android_gui_session_NativeFrameBitmap_write(JNIEnv *env, jobject self,
        jobject bitmap, jint x, jint y, jint width, jint height, jobject buffer) {
    (void)self;
    AndroidBitmapInfo info;
    if (width <= 0 || height <= 0 || x < 0 || y < 0 ||
            AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS ||
            info.format != ANDROID_BITMAP_FORMAT_RGBA_8888 ||
            (uint64_t)x + width > info.width || (uint64_t)y + height > info.height ||
            (uint64_t)info.width * 4 > info.stride) {
        return JNI_FALSE;
    }
    const uint8_t *source = (*env)->GetDirectBufferAddress(env, buffer);
    if (!source || (*env)->GetDirectBufferCapacity(env, buffer) != (int64_t)width * height * 4) {
        return JNI_FALSE;
    }
    void *pixels;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS) {
        return JNI_FALSE;
    }
    uint8_t *row = (uint8_t *)pixels + (size_t)y * info.stride + (size_t)x * 4;
    for (int iy = 0; iy < height; ++iy) {
        int ix = 0;
#if defined(__aarch64__)
        // Desktop pixels are normally opaque. Convert sixteen pixels with
        // one interleaved load and store, retaining alpha for mixed blocks.
        for (; ix <= width - 16; ix += 16) {
            uint8x16x4_t bgra = vld4q_u8(source + (size_t)ix * 4);
            uint8x16x4_t rgba = {{ bgra.val[2], bgra.val[1], bgra.val[0], bgra.val[3] }};
            if (vminvq_u8(rgba.val[3]) != 255) {
                for (int c = 0; c < 3; ++c) {
                    uint16x8_t lo = vmull_u8(vget_low_u8(rgba.val[c]), vget_low_u8(rgba.val[3]));
                    uint16x8_t hi = vmull_high_u8(rgba.val[c], rgba.val[3]);
                    lo = vaddq_u16(lo, vdupq_n_u16(128));
                    hi = vaddq_u16(hi, vdupq_n_u16(128));
                    rgba.val[c] = vcombine_u8(vshrn_n_u16(vsraq_n_u16(lo, lo, 8), 8),
                                              vshrn_n_u16(vsraq_n_u16(hi, hi, 8), 8));
                }
            }
            vst4q_u8(row + (size_t)ix * 4, rgba);
        }
#endif
        for (; ix < width; ++ix) {
            const uint8_t *s = source + (size_t)ix * 4;
            uint8_t *d = row + (size_t)ix * 4;
            d[0] = premultiply(s[2], s[3]);
            d[1] = premultiply(s[1], s[3]);
            d[2] = premultiply(s[0], s[3]);
            d[3] = s[3];
        }
        source += (size_t)width * 4;
        if (iy + 1 < height) row += info.stride;
    }
    return AndroidBitmap_unlockPixels(env, bitmap) == ANDROID_BITMAP_RESULT_SUCCESS;
}
