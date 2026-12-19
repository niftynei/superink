#include <jni.h>
#include "superink_internal.h"

/* All entry points are private statics on InkDocument. Its direct buffer
 * owns the canvas and stays reachable throughout every native call. */
#define JNI(ret, name) JNIEXPORT ret JNICALL Java_dev_superink_InkDocument_##name
#define CONTEXT JNIEnv *env, jclass cls __attribute__((unused))
#define DOC CONTEXT, jobject buffer

static ink_canvas *canvas(JNIEnv *env, jobject buffer) {
    return (*env)->GetDirectBufferAddress(env, buffer);
}

JNI(jint, bytes)(CONTEXT, jint w, jint h, jint points, jint strokes) {
    (void)env;
    if (points <= 0 || strokes <= 0) return 0;
    size_t size = ink_screen_bytes(w,h,points,strokes);
    return size > INT32_MAX ? 0 : (jint)size;
}

JNI(jboolean, init)(DOC, jint w, jint h, jint points, jint strokes) {
    return ink_screen_init(canvas(env,buffer), (*env)->GetDirectBufferCapacity(env,buffer),
                    w,h,points,strokes) != NULL;
}

JNI(jboolean, markerFrame)(DOC) { return ink_marker_frame(canvas(env,buffer)); }
JNI(void, prepareMarkerScreen)(DOC) { ink_prepare_marker_screen(canvas(env,buffer)); }

JNI(jboolean, start)(DOC, jint tool, jfloat diameter, jfloat x, jfloat y, jfloat p) {
    return ink_begin(canvas(env,buffer), (ink_tool)tool, diameter,
                     (ink_point){x,y,p,0});
}

JNI(jboolean, add)(DOC, jfloat x, jfloat y, jfloat p, jint ms) {
    return ink_append(canvas(env,buffer), (ink_point){x,y,p,(uint32_t)ms});
}

JNI(jboolean, resume)(DOC, jfloat x, jfloat y, jfloat p, jint ms) {
    return ink_resume(canvas(env,buffer), (ink_point){x,y,p,(uint32_t)ms});
}

JNI(jboolean, finish)(DOC) { return ink_commit(canvas(env,buffer)); }
JNI(void, cancel)(DOC) { ink_cancel(canvas(env,buffer)); }
JNI(jboolean, undo)(DOC) { return ink_undo(canvas(env,buffer)); }
JNI(jboolean, redo)(DOC) { return ink_redo(canvas(env,buffer)); }
JNI(jboolean, clear)(DOC) { return ink_clear(canvas(env,buffer)); }
JNI(void, reset)(DOC) { ink_reset(canvas(env,buffer)); }
JNI(jboolean, canRedo)(DOC) { return ink_can_redo(canvas(env,buffer)); }
JNI(jint, count)(DOC) { return (jint)ink_count(canvas(env,buffer)); }

JNI(jfloatArray, readStroke)(DOC, jint index, jfloatArray metadata, jboolean copy_samples) {
    ink_stroke stroke;
    if (!ink_get_stroke(canvas(env,buffer),index,&stroke)) return NULL;
    jfloat info[2] = {(jfloat)stroke.tool, stroke.width};
    (*env)->SetFloatArrayRegion(env,metadata,0,2,info);
    if (!copy_samples) return metadata;
    jfloatArray out = (*env)->NewFloatArray(env, (jsize)(stroke.count * 4));
    if (!out || !stroke.count) return out;
    jfloat *dest = (*env)->GetPrimitiveArrayCritical(env,out,NULL);
    if (!dest) return NULL;
    for (size_t i = 0; i < stroke.count; i++) {
        ink_point p = stroke.points[i];
        dest[4*i] = p.x;
        dest[4*i+1] = p.y;
        dest[4*i+2] = p.pressure;
        dest[4*i+3] = (float)p.time_ms;
    }
    (*env)->ReleasePrimitiveArrayCritical(env,out,dest,0);
    return out;
}

JNI(jboolean, rect)(DOC, jboolean dirty, jintArray out) {
    if (!out || (*env)->GetArrayLength(env,out) < 4) return JNI_FALSE;
    ink_canvas *c = canvas(env,buffer);
    ink_rect r;
    bool valid = dirty ? ink_take_dirty(c,&r) : ink_bounds(c,&r);
    jint coords[4] = {r.left,r.top,r.right,r.bottom};
    (*env)->SetIntArrayRegion(env,out,0,4,coords);
    return valid;
}

JNI(void, read)(DOC, jint stride, jint x, jint y, jint w, jint h, jintArray out) {
    const uint8_t *src = ink_pixels(canvas(env,buffer)) + y * stride + x;
    jint *dest = (*env)->GetPrimitiveArrayCritical(env,out,NULL);
    if (!dest) return;
    for (int row = 0; row < h; row++) {
        for (int col = 0; col < w; col++) {
            unsigned gray = src[row*stride+col];
            dest[row*w+col] = (jint)(0xff000000u | gray * 0x010101u);
        }
    }
    (*env)->ReleasePrimitiveArrayCritical(env,out,dest,0);
}

JNI(jbyteArray, encodeFile)(DOC) {
    ink_canvas *c = canvas(env,buffer);
    size_t size = ink_encoded_size(c);
    if (!size || size > INT32_MAX) return NULL;
    jbyteArray file = (*env)->NewByteArray(env,(jsize)size);
    if (!file) return NULL;
    jbyte *dest = (*env)->GetByteArrayElements(env,file,NULL);
    if (!dest) return NULL;
    bool ok = ink_encode(c,dest,size);
    (*env)->ReleaseByteArrayElements(env,file,dest,ok ? 0 : JNI_ABORT);
    return ok ? file : NULL;
}

JNI(jboolean, decodeFile)(DOC, jbyteArray file) {
    jsize n = (*env)->GetArrayLength(env,file);
    jbyte *data = (*env)->GetByteArrayElements(env,file,NULL);
    if (!data) return JNI_FALSE;
    bool ok = ink_decode(canvas(env,buffer),data,(size_t)n);
    (*env)->ReleaseByteArrayElements(env,file,data,JNI_ABORT);
    return ok;
}
