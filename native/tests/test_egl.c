/* Test helper for the managed bindings: gives the calling thread a headless GL context. */
#include "egl_context.h"

__attribute__((visibility("default"))) int xime_test_init_context(int size) { return initContext(size); }

#ifdef XIME_TEST_JNI
#include <jni.h>
JNIEXPORT jboolean JNICALL Java_XimeGraphicsJniTest_initContext(JNIEnv* env, jclass type, jint size) {
    (void)env; (void)type;
    return initContext(size) ? JNI_TRUE : JNI_FALSE;
}
#endif
