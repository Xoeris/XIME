/* JNI adapter behind xime.media.ui.PlayerSwipePolicy (XIME.Media). Only the media C ABI is used. */
#include <XIME/xime_media.h>

#include <jni.h>
#include <stdint.h>
#include <stdlib.h>

#define FN(name) Java_xime_media_ui_PlayerSwipePolicy_native##name
#define MOTION(name) Java_xime_media_ui_PlayerSwipePolicy_00024RecentMotion_native##name
#define STATE(handle) ((xime_swipe_motion*)(intptr_t)(handle))

JNIEXPORT jboolean JNICALL FN(CanStart)(JNIEnv* env, jclass type, jfloat dx, jfloat dy, jfloat slop) {
    (void)env; (void)type;
    return xime_swipe_can_start(dx, dy, slop) != 0;
}

JNIEXPORT jfloat JNICALL FN(Progress)(JNIEnv* env, jclass type, jfloat offsetY, jfloat travel, jboolean collapsed) {
    (void)env; (void)type;
    return xime_swipe_progress(offsetY, travel, collapsed);
}

JNIEXPORT jboolean JNICALL FN(ShouldCommit)(JNIEnv* env, jclass type, jboolean cancelled, jfloat progress,
                                            jfloat directed, jfloat horizontal, jfloat minimum, jfloat distance,
                                            jfloat slop) {
    (void)env; (void)type;
    return xime_swipe_should_commit(cancelled, progress, directed, horizontal, minimum, distance, slop) != 0;
}

/* Instance methods, so the Java object cannot be finalized while one runs. A new state is all zero. */
JNIEXPORT jlong JNICALL MOTION(Create)(JNIEnv* env, jobject self) {
    (void)env; (void)self;
    return (jlong)(intptr_t)calloc(1, sizeof(xime_swipe_motion));
}

JNIEXPORT void JNICALL MOTION(Destroy)(JNIEnv* env, jobject self, jlong handle) {
    (void)env; (void)self;
    free(STATE(handle));
}

JNIEXPORT void JNICALL MOTION(Reset)(JNIEnv* env, jobject self, jlong handle, jfloat y, jlong time) {
    (void)env; (void)self;
    xime_swipe_reset(STATE(handle), y, time);
}

JNIEXPORT void JNICALL MOTION(Add)(JNIEnv* env, jobject self, jlong handle, jfloat y, jlong time, jfloat slop) {
    (void)env; (void)self;
    xime_swipe_add(STATE(handle), y, time, slop);
}

JNIEXPORT jboolean JNICALL MOTION(Stopped)(JNIEnv* env, jobject self, jlong handle, jlong now) {
    (void)env; (void)self;
    return xime_swipe_stopped(STATE(handle), now) != 0;
}

JNIEXPORT jint JNICALL MOTION(ReleaseDirection)(JNIEnv* env, jobject self, jlong handle, jfloat slop) {
    (void)env; (void)self;
    return xime_swipe_release_direction(STATE(handle), slop);
}
