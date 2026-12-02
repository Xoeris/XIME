/* JNI adapter for xime.interop.jni. Only the C ABI is used. */
#include <XIME/xime.h>

#include <jni.h>
#include <stdint.h>

JNIEXPORT jint JNICALL Java_xime_interop_jni_Xime_nativeAbiVersion(JNIEnv* env, jclass type) {
    (void)env; (void)type;
    return (jint)xime_abi_version();
}

/* XIME strings are static ASCII, so they are valid modified UTF-8. */
JNIEXPORT jstring JNICALL Java_xime_interop_jni_Xime_nativeVersionString(JNIEnv* env, jclass type) {
    (void)type;
    return (*env)->NewStringUTF(env, xime_version_string());
}

JNIEXPORT jstring JNICALL Java_xime_interop_jni_Xime_nativeStatusString(JNIEnv* env, jclass type, jint status) {
    (void)type;
    return (*env)->NewStringUTF(env, xime_status_string(status));
}

JNIEXPORT jint JNICALL Java_xime_interop_jni_XimeContext_nativeCreate(JNIEnv* env, jclass type, jint abi, jlongArray out) {
    (void)type;
    xime_context* context = NULL;
    if (out == NULL || (*env)->GetArrayLength(env, out) < 1) return XIME_ERROR_INVALID_ARGUMENT;
    xime_status status = xime_context_create((uint32_t)abi, &context);
    jlong handle = (jlong)(intptr_t)context;
    (*env)->SetLongArrayRegion(env, out, 0, 1, &handle);
    return status;
}

JNIEXPORT void JNICALL Java_xime_interop_jni_XimeContext_nativeDestroy(JNIEnv* env, jclass type, jlong handle) {
    (void)env; (void)type;
    xime_context_destroy((xime_context*)(intptr_t)handle);
}
