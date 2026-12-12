#include <jni.h>
#include <math.h>
#include <stdlib.h>
#include <string.h>
#include <android/log.h>
#include "lucine-motion.h"

#define LOG_TAG "LucineAI"
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, LOG_TAG, __VA_ARGS__)

/**
 * Lucine Motion-Compensated Frame Interpolator v13.0
 *
 * This replaces the old "global push" mesh warp (which just translated every
 * vertex by a fixed 25%-of-width offset) with real per-block motion estimation
 * between the previous and current captured frames, followed by bilinear
 * sampling of that motion field onto the warp mesh. That means:
 *
 *  - Static scenes / static cameras produce ~zero motion vectors -> no warp.
 *  - Panning scenes produce a roughly uniform vector field -> smooth pan.
 *  - Local motion (a hand moving, a ball flying) is captured locally instead
 *    of dragging the whole frame with it.
 *
 * Pipeline per captured frame pair:
 *   1. Downsample RGB_565 buffers to 8-bit luma for cheap comparison.
 *   2. Diamond-search block matching, block by block, to find each block's
 *      best-match motion vector in the other frame (SAD cost).
 *   3. Low-confidence (flat/textureless) blocks borrow from confident
 *      neighbors so block matching noise doesn't show up as jitter.
 *   4. At draw time, nativeFillFlowMeshFromMotion bilinearly samples this
 *      sparse block-vector field at each mesh vertex and scales it by the
 *      interpolation fraction (alpha) and direction, instead of applying one
 *      fixed vector to the whole frame.
 */

/**
 * Computes a sparse motion field between two downsampled RGB_565 frames and
 * stores it for later mesh sampling. Call this on a background thread for
 * each new captured frame pair -- never on the draw thread.
 * prevBuffer/currBuffer must be direct java.nio.ByteBuffers wrapping RGB_565
 * pixel data of size width*height*2 bytes.
 */
JNIEXPORT void JNICALL
Java_xime_media_utils_VideoInterpolation_nativeComputeMotionField(
        JNIEnv *env, jobject thiz,
        jobject prevBuffer, jobject currBuffer,
        jint width, jint height) {
    lucineCompute((const unsigned short *) (*env)->GetDirectBufferAddress(env, prevBuffer),
                  (const unsigned short *) (*env)->GetDirectBufferAddress(env, currBuffer), width, height);
}

/**
 * Smootherstep ease curve for the alpha ramp between hardware frames.
 * Replaces the old degree-10 polynomial, which could exceed [0,1] before
 * clamping and effectively behaved like a step function near the ends.
 */
JNIEXPORT jfloat JNICALL
Java_xime_media_utils_VideoInterpolation_nativeInterpolate(JNIEnv *env, jobject thiz, jfloat start, jfloat target, jfloat fraction) {
    float t = fraction;
    if (t < 0.0f) t = 0.0f;
    if (t > 1.0f) t = 1.0f;
    float factor = t * t * t * (t * (t * 6.0f - 15.0f) + 10.0f); // smootherstep
    return start + (target - start) * factor;
}

/**
 * Builds the warp mesh from the real motion field computed by
 * nativeComputeMotionField, instead of a fabricated global displacement.
 * direction: +1 warps toward curr, -1 warps toward prev.
 * out_mesh must be sized (mesh_width+1)*(mesh_height+1)*2.
 */
JNIEXPORT void JNICALL
Java_xime_media_utils_VideoInterpolation_nativeFillFlowMeshFromMotion(
        JNIEnv *env, jobject thiz,
        jint mesh_width, jint mesh_height,
        jfloat width, jfloat height,
        jfloat alpha, jfloat direction,
        jfloatArray out_mesh) {

    jfloat *verts = (*env)->GetFloatArrayElements(env, out_mesh, NULL);
    if (verts == NULL) return;

    lucineMesh(mesh_width, mesh_height, width, height, alpha, direction, verts);

    (*env)->ReleaseFloatArrayElements(env, out_mesh, verts, 0);
}

/**
 * Legacy entry point kept for source compatibility; delegates to the real
 * motion-compensated path. If no motion field has been computed yet, this
 * degrades to an identity mesh (no warp) rather than the old fake
 * fixed-percentage-of-width push.
 */
JNIEXPORT void JNICALL
Java_xime_media_utils_VideoInterpolation_nativeFillFlowMesh(
        JNIEnv *env, jobject thiz,
        jint mesh_width, jint mesh_height,
        jfloat width, jfloat height,
        jfloat alpha, jfloat direction,
        jfloatArray out_mesh) {
    Java_xime_media_utils_VideoInterpolation_nativeFillFlowMeshFromMotion(
            env, thiz, mesh_width, mesh_height, width, height, alpha, direction, out_mesh);
}

/** XIME.Studio's way in to the same matcher and mesh (xime.studio.MotionField), for the editor's slow motion. */
JNIEXPORT void JNICALL
Java_xime_studio_MotionField_compute(JNIEnv *env, jclass type, jobject prevBuffer, jobject currBuffer,
                                     jint width, jint height) {
    Java_xime_media_utils_VideoInterpolation_nativeComputeMotionField(env, type, prevBuffer, currBuffer, width, height);
}

JNIEXPORT void JNICALL
Java_xime_studio_MotionField_mesh(JNIEnv *env, jclass type, jint mesh_width, jint mesh_height,
                                  jfloat width, jfloat height, jfloat alpha, jfloat direction, jfloatArray out_mesh) {
    Java_xime_media_utils_VideoInterpolation_nativeFillFlowMeshFromMotion(
            env, type, mesh_width, mesh_height, width, height, alpha, direction, out_mesh);
}
