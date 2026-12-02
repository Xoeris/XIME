/* JNI adapter for xime.interop.jni.graphics. Only the graphics C ABI is used. */
#include <XIME/xime_graphics.h>

#include <jni.h>
#include <string.h>

#define FN(cls, name) Java_xime_interop_jni_graphics_##cls##_native##name
#define PTR(type, value) ((type*)(intptr_t)(value))
#define PACING_VALUES 5
#define GLASS_VALUES 17

/* Java passes an image as (handle, width, height). */
static xime_image image(jlong handle, jint width, jint height) {
    xime_image i = {(uint64_t)handle, width, height};
    return i;
}

static void put_image(JNIEnv* env, jlongArray out, xime_image i) {
    jlong const values[3] = {(jlong)i.handle, i.width, i.height};
    (*env)->SetLongArrayRegion(env, out, 0, 3, values);
}

static void put_handle(JNIEnv* env, jlongArray out, void* handle) {
    jlong const value = (jlong)(intptr_t)handle;
    (*env)->SetLongArrayRegion(env, out, 0, 1, &value);
}

JNIEXPORT jint JNICALL FN(XimeDevice, Create)(JNIEnv* env, jclass type, jint abi, jint backend, jlongArray out) {
    (void)type;
    xime_device* device = NULL;
    xime_status status = xime_device_create((uint32_t)abi, backend, &device);
    put_handle(env, out, device);
    return status;
}

JNIEXPORT void JNICALL FN(XimeDevice, Destroy)(JNIEnv* env, jclass type, jlong device) {
    (void)env; (void)type;
    xime_device_destroy(PTR(xime_device, device));
}

JNIEXPORT jint JNICALL FN(XimeDevice, Capabilities)(JNIEnv* env, jclass type, jlong device, jintArray numbers,
                                                    jobjectArray names) {
    (void)type;
    xime_capabilities c;
    memset(&c, 0, sizeof(c));
    c.struct_size = sizeof(c);
    xime_status status = xime_device_get_capabilities(PTR(xime_device, device), &c);
    if (status != XIME_OK) return status;
    jint const values[2] = {c.backend, c.max_image_size};
    (*env)->SetIntArrayRegion(env, numbers, 0, 2, values);
    (*env)->SetObjectArrayElement(env, names, 0, (*env)->NewStringUTF(env, c.device_name));
    (*env)->SetObjectArrayElement(env, names, 1, (*env)->NewStringUTF(env, c.api_version));
    return status;
}

JNIEXPORT jint JNICALL FN(XimeDevice, CreateImage)(JNIEnv* env, jclass type, jlong device, jint width, jint height,
                                                   jbyteArray pixels, jlongArray out) {
    (void)type;
    jbyte* data = NULL;
    size_t size = 0;
    if (pixels) {
        size = (size_t)(*env)->GetArrayLength(env, pixels);
        data = (*env)->GetByteArrayElements(env, pixels, NULL);
        if (!data) return XIME_ERROR_OUT_OF_MEMORY;
    }
    xime_image result = {0, 0, 0};
    xime_status status = xime_image_create(PTR(xime_device, device), width, height, data, size, &result);
    if (data) (*env)->ReleaseByteArrayElements(env, pixels, data, JNI_ABORT);
    put_image(env, out, result);
    return status;
}

JNIEXPORT void JNICALL FN(XimeDevice, DestroyImage)(JNIEnv* env, jclass type, jlong device, jlong handle, jint width,
                                                    jint height) {
    (void)env; (void)type;
    xime_image_destroy(PTR(xime_device, device), image(handle, width, height));
}

JNIEXPORT jint JNICALL FN(XimeDevice, ReadImage)(JNIEnv* env, jclass type, jlong device, jlong handle, jint width,
                                                 jint height, jbyteArray out) {
    (void)type;
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    size_t const size = (size_t)(*env)->GetArrayLength(env, out);
    jbyte* data = (*env)->GetByteArrayElements(env, out, NULL);
    if (!data) return XIME_ERROR_OUT_OF_MEMORY;
    xime_status status = xime_image_read(PTR(xime_device, device), image(handle, width, height), data, size);
    (*env)->ReleaseByteArrayElements(env, out, data, status == XIME_OK ? 0 : JNI_ABORT);
    return status;
}

JNIEXPORT jint JNICALL FN(Upscaler, Create)(JNIEnv* env, jclass type, jlong device, jint quality, jlongArray out) {
    (void)type;
    xime_upscaler* upscaler = NULL;
    xime_status status = xime_upscaler_create(PTR(xime_device, device), quality, &upscaler);
    put_handle(env, out, upscaler);
    return status;
}

JNIEXPORT void JNICALL FN(Upscaler, Destroy)(JNIEnv* env, jclass type, jlong upscaler) {
    (void)env; (void)type;
    xime_upscaler_destroy(PTR(xime_upscaler, upscaler));
}

JNIEXPORT jint JNICALL FN(Upscaler, Process)(JNIEnv* env, jclass type, jlong upscaler, jlong handle, jint width,
                                             jint height, jint targetWidth, jint targetHeight, jlongArray out) {
    (void)type;
    xime_image result = {0, 0, 0};
    xime_status status = xime_upscaler_process(PTR(xime_upscaler, upscaler), image(handle, width, height), targetWidth,
                                               targetHeight, &result);
    put_image(env, out, result);
    return status;
}

JNIEXPORT jint JNICALL FN(Upscaler, ResetHistory)(JNIEnv* env, jclass type, jlong upscaler) {
    (void)env; (void)type;
    return xime_upscaler_reset_history(PTR(xime_upscaler, upscaler));
}

JNIEXPORT void JNICALL FN(PacingConfig, Defaults)(JNIEnv* env, jclass type, jfloatArray out) {
    (void)type;
    xime_frame_pacing_config c;
    xime_frame_pacing_config_init(&c);
    jfloat const v[PACING_VALUES] = {c.target_refresh_hz, (jfloat)c.frame_multiplier, c.max_added_latency_ms,
                                     c.min_real_fps, c.smoothing_alpha};
    (*env)->SetFloatArrayRegion(env, out, 0, PACING_VALUES, v);
}

JNIEXPORT jint JNICALL FN(FrameGenerator, Create)(JNIEnv* env, jclass type, jlong device, jfloatArray config,
                                                  jlongArray out) {
    (void)type;
    if (!config || (*env)->GetArrayLength(env, config) != PACING_VALUES) return XIME_ERROR_INVALID_ARGUMENT;
    jfloat v[PACING_VALUES];
    (*env)->GetFloatArrayRegion(env, config, 0, PACING_VALUES, v);
    xime_frame_pacing_config c = {sizeof(c), v[0], (int32_t)v[1], v[2], v[3], v[4]};
    xime_frame_generator* generator = NULL;
    xime_status status = xime_frame_generator_create(PTR(xime_device, device), &c, &generator);
    put_handle(env, out, generator);
    return status;
}

JNIEXPORT void JNICALL FN(FrameGenerator, Destroy)(JNIEnv* env, jclass type, jlong generator) {
    (void)env; (void)type;
    xime_frame_generator_destroy(PTR(xime_frame_generator, generator));
}

/* images: color, motion vectors, depth as (handle, width, height) triples. */
JNIEXPORT jint JNICALL FN(FrameGenerator, Submit)(JNIEnv* env, jclass type, jlong generator, jlongArray images,
                                                  jdoubleArray decision) {
    (void)type;
    jlong v[9];
    (*env)->GetLongArrayRegion(env, images, 0, 9, v);
    xime_pacing_decision d = {sizeof(d), 0, 0, 0, 0};
    xime_status status = xime_frame_generator_submit(
        PTR(xime_frame_generator, generator), image(v[0], (jint)v[1], (jint)v[2]), image(v[3], (jint)v[4], (jint)v[5]),
        image(v[6], (jint)v[7], (jint)v[8]), &d);
    jdouble const result[4] = {d.should_generate, d.generated_frames_to_emit, d.interpolation_phase,
                               d.target_interval_ms};
    (*env)->SetDoubleArrayRegion(env, decision, 0, 4, result);
    return status;
}

JNIEXPORT jint JNICALL FN(FrameGenerator, Generate)(JNIEnv* env, jclass type, jlong generator, jfloat phase,
                                                    jlongArray out) {
    (void)type;
    xime_image result = {0, 0, 0};
    xime_status status = xime_frame_generator_generate(PTR(xime_frame_generator, generator), phase, &result);
    put_image(env, out, result);
    return status;
}

JNIEXPORT jint JNICALL FN(FrameGenerator, Reset)(JNIEnv* env, jclass type, jlong generator) {
    (void)env; (void)type;
    return xime_frame_generator_reset(PTR(xime_frame_generator, generator));
}

JNIEXPORT void JNICALL FN(GlassConfig, Defaults)(JNIEnv* env, jclass type, jfloatArray out) {
    (void)type;
    xime_glass_config c;
    xime_glass_config_init(&c);
    jfloat const v[GLASS_VALUES] = {
        (jfloat)c.iterations, c.radius, c.downsample_scale, c.tint_rgba[0], c.tint_rgba[1], c.tint_rgba[2],
        c.tint_rgba[3], c.saturation, c.brightness, c.noise_intensity, c.corner_radius, c.border_rgba[0],
        c.border_rgba[1], c.border_rgba[2], c.border_rgba[3], c.border_width, c.opacity};
    (*env)->SetFloatArrayRegion(env, out, 0, GLASS_VALUES, v);
}

JNIEXPORT jint JNICALL FN(Glass, Create)(JNIEnv* env, jclass type, jlong device, jfloatArray config, jlongArray out) {
    (void)type;
    if (!config || (*env)->GetArrayLength(env, config) != GLASS_VALUES) return XIME_ERROR_INVALID_ARGUMENT;
    jfloat v[GLASS_VALUES];
    (*env)->GetFloatArrayRegion(env, config, 0, GLASS_VALUES, v);
    xime_glass_config c = {sizeof(c), (int32_t)v[0], v[1], v[2], {v[3], v[4], v[5], v[6]}, v[7], v[8], v[9], v[10],
                           {v[11], v[12], v[13], v[14]}, v[15], v[16]};
    xime_glass* glass = NULL;
    xime_status status = xime_glass_create(PTR(xime_device, device), &c, &glass);
    put_handle(env, out, glass);
    return status;
}

JNIEXPORT void JNICALL FN(Glass, Destroy)(JNIEnv* env, jclass type, jlong glass) {
    (void)env; (void)type;
    xime_glass_destroy(PTR(xime_glass, glass));
}

JNIEXPORT jint JNICALL FN(Glass, Blur)(JNIEnv* env, jclass type, jlong glass, jlong handle, jint width, jint height,
                                       jlongArray out) {
    (void)type;
    xime_image result = {0, 0, 0};
    xime_status status = xime_glass_blur(PTR(xime_glass, glass), image(handle, width, height), &result);
    put_image(env, out, result);
    return status;
}

JNIEXPORT jint JNICALL FN(Glass, Composite)(JNIEnv* env, jclass type, jlong glass, jlong blurred, jint blurredWidth,
                                            jint blurredHeight, jlong target, jint targetWidth, jint targetHeight) {
    (void)env; (void)type;
    return xime_glass_composite(PTR(xime_glass, glass), image(blurred, blurredWidth, blurredHeight),
                                image(target, targetWidth, targetHeight));
}
