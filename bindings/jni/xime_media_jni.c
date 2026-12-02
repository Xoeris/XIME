/* JNI adapter behind xime.media.Queue (XIME.Media). Only the media C ABI is used. */
#include <XIME/xime_media.h>

#include <jni.h>
#include <stdint.h>

#define FN(name) Java_xime_media_Queue_native##name
#define QUEUE(handle) ((xime_queue*)(intptr_t)(handle))

/* These are instance methods, so the Java object cannot be finalized while one runs. */

JNIEXPORT jlong JNICALL FN(Create)(JNIEnv* env, jobject self, jlong seed) {
    (void)env; (void)self;
    xime_queue* queue = NULL;
    xime_queue_create(XIME_MEDIA_ABI_VERSION, seed, &queue);
    return (jlong)(intptr_t)queue;
}

JNIEXPORT void JNICALL FN(Destroy)(JNIEnv* env, jobject self, jlong handle) {
    (void)env; (void)self;
    xime_queue_destroy(QUEUE(handle));
}

JNIEXPORT jint JNICALL FN(SetItems)(JNIEnv* env, jobject self, jlong handle, jlongArray ids) {
    (void)self;
    jsize const count = (*env)->GetArrayLength(env, ids);
    jlong* data = (*env)->GetLongArrayElements(env, ids, NULL);
    if (!data) return XIME_ERROR_OUT_OF_MEMORY;
    xime_status const status = xime_queue_set_items(QUEUE(handle), (const uint64_t*)data, (size_t)count);
    (*env)->ReleaseLongArrayElements(env, ids, data, JNI_ABORT);
    return status;
}

JNIEXPORT jint JNICALL FN(SetShuffle)(JNIEnv* env, jobject self, jlong handle, jboolean enabled, jboolean reorder) {
    (void)env; (void)self;
    return xime_queue_set_shuffle(QUEUE(handle), enabled, reorder);
}

JNIEXPORT void JNICALL FN(SetRepeat)(JNIEnv* env, jobject self, jlong handle, jint mode) {
    (void)env; (void)self;
    xime_queue_set_repeat(QUEUE(handle), mode);
}

JNIEXPORT void JNICALL FN(JumpTo)(JNIEnv* env, jobject self, jlong handle, jint index) {
    (void)env; (void)self;
    xime_queue_jump_to(QUEUE(handle), index);
}

JNIEXPORT jint JNICALL FN(CurrentIndex)(JNIEnv* env, jobject self, jlong handle) {
    (void)env; (void)self;
    int32_t index = -1;
    return xime_queue_current_index(QUEUE(handle), &index) == XIME_OK ? index : -1;
}

/* Operations as in Queue.java: 0 current, 1 next, 2 previous, 3 peek next, 4 peek previous. */
JNIEXPORT jlong JNICALL FN(Item)(JNIEnv* env, jobject self, jlong handle, jint operation) {
    (void)env; (void)self;
    xime_status (XIME_CALL *const calls[])(xime_queue*, uint64_t*) XIME_NOEXCEPT = {
        xime_queue_current, xime_queue_next, xime_queue_previous, xime_queue_peek_next, xime_queue_peek_previous};
    uint64_t item = 0;
    if (operation >= 0 && operation < 5) calls[operation](QUEUE(handle), &item);
    return (jlong)item;
}

JNIEXPORT jboolean JNICALL FN(Remove)(JNIEnv* env, jobject self, jlong handle, jint position) {
    (void)env; (void)self;
    return xime_queue_remove(QUEUE(handle), position) == XIME_OK;
}

JNIEXPORT jboolean JNICALL FN(Move)(JNIEnv* env, jobject self, jlong handle, jint from, jint to) {
    (void)env; (void)self;
    return xime_queue_move(QUEUE(handle), from, to) == XIME_OK;
}

JNIEXPORT jlongArray JNICALL FN(Items)(JNIEnv* env, jobject self, jlong handle) {
    (void)self;
    size_t count = 0;
    if (xime_queue_items(QUEUE(handle), NULL, 0, &count) != XIME_OK) return NULL;
    jlongArray result = (*env)->NewLongArray(env, (jsize)count);
    if (!result || count == 0) return result;
    jlong* data = (*env)->GetLongArrayElements(env, result, NULL);
    if (!data) return NULL;
    size_t written = 0;
    xime_queue_items(QUEUE(handle), (uint64_t*)data, count, &written);
    (*env)->ReleaseLongArrayElements(env, result, data, 0);
    return result;
}
