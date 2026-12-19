#include <android/bitmap.h>
#include <jni.h>
#include "superink_internal.h"

/* Upload just the dirty subrectangle of an A8 tile, or render a cropped
 * opaque snapshot directly from the core. The platform may pad each row. */
JNIEXPORT jboolean JNICALL Java_dev_superink_InkTiles_copy(
    JNIEnv *env, jclass cls, jobject buffer, jobject bitmap,
    jint x, jint y, jint w, jint h, jint dest_x, jint dest_y, jboolean preview,
    jboolean screen_markers) {
    (void)cls;
    ink_canvas *canvas = (*env)->GetDirectBufferAddress(env, buffer);
    AndroidBitmapInfo info;
    if (!canvas || AndroidBitmap_getInfo(env, bitmap, &info) != ANDROID_BITMAP_RESULT_SUCCESS)
        return JNI_FALSE;

    ink_format format;
    if (info.format == ANDROID_BITMAP_FORMAT_A_8)
        format = preview ? INK_ALPHA8_ERASE_HATCH : INK_ALPHA8;
    else if (info.format == ANDROID_BITMAP_FORMAT_RGBA_8888) format = INK_RGBA8888;
    else return JNI_FALSE;
    if (x < 0 || y < 0 || w <= 0 || h <= 0 || x > INT32_MAX-w || y > INT32_MAX-h ||
        dest_x < 0 || dest_y < 0 || (uint32_t)dest_x + w > info.width ||
        (uint32_t)dest_y + h > info.height) return JNI_FALSE;

    void *pixels;
    if (AndroidBitmap_lockPixels(env, bitmap, &pixels) != ANDROID_BITMAP_RESULT_SUCCESS)
        return JNI_FALSE;
    size_t offset = (size_t)dest_y * info.stride + dest_x * (format == INK_RGBA8888 ? 4u : 1u);
    size_t bytes = (size_t)info.height * info.stride;
    ink_rect area = {x,y,x+w,y+h};
    bool ok = false;
    if (offset < bytes) {
        uint8_t *dest = (uint8_t *)pixels + offset;
        ok = screen_markers && info.format == ANDROID_BITMAP_FORMAT_A_8
                ? ink_copy_marker_screen(canvas,area,preview,dest,bytes-offset,info.stride)
                : ink_copy_pixels(canvas,area,format,dest,bytes-offset,info.stride);
    }
    return AndroidBitmap_unlockPixels(env, bitmap) == ANDROID_BITMAP_RESULT_SUCCESS && ok;
}
