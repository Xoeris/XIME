/*
 * XIME graphics C ABI: NGPER, NGFG and Glass for C and foreign-function callers. Rules are in ABI.md.
 *
 * Use a device and everything made from it on one thread. Destroy effects before their device.
 * OpenGL ES: the host creates the context, which must be current for every call. An image handle is the GL
 * texture name, so a host RGBA8 texture can be passed as {name, width, height}; the host keeps ownership.
 */
#ifndef XIME_XIME_GRAPHICS_H
#define XIME_XIME_GRAPHICS_H

#include <XIME/xime.h>

#include <stddef.h>

#if defined(_WIN32)
#  if defined(XIME_GRAPHICS_BUILD)
#    define XIME_GRAPHICS_API __declspec(dllexport)
#  else
#    define XIME_GRAPHICS_API __declspec(dllimport)
#  endif
#else
#  define XIME_GRAPHICS_API __attribute__((visibility("default")))
#endif

#ifdef __cplusplus
extern "C" {
#endif

#define XIME_GRAPHICS_ABI_VERSION_MAJOR 0u
#define XIME_GRAPHICS_ABI_VERSION_MINOR 1u
#define XIME_GRAPHICS_ABI_VERSION ((XIME_GRAPHICS_ABI_VERSION_MAJOR << 16) | XIME_GRAPHICS_ABI_VERSION_MINOR)

typedef int32_t xime_backend;
#define XIME_BACKEND_OPENGL_ES 0
/* Vulkan: XIME makes its own VkDevice, so images are exchanged through xime_image_create and xime_image_read. */
#define XIME_BACKEND_VULKAN 1

/* NGPER quality presets. AUTO picks one from the detected hardware. */
#define XIME_QUALITY_AUTO (-1)
#define XIME_QUALITY_PERFORMANCE 0
#define XIME_QUALITY_BALANCED 1
#define XIME_QUALITY_QUALITY 2
#define XIME_QUALITY_ULTRA 3

typedef struct xime_device xime_device;
typedef struct xime_upscaler xime_upscaler;
typedef struct xime_frame_generator xime_frame_generator;
typedef struct xime_glass xime_glass;

/* An RGBA8 image on the GPU. All zero means "no image". */
typedef struct xime_image {
    uint64_t handle;
    int32_t width;
    int32_t height;
} xime_image;

/*
 * Structs starting with struct_size: set it to sizeof(the struct), or let the matching _init function do so.
 */
typedef struct xime_capabilities {
    uint32_t struct_size;
    xime_backend backend;
    int32_t max_image_size;
    char device_name[128]; /* NUL-terminated, truncated if longer */
    char api_version[128];
} xime_capabilities;

typedef struct xime_frame_pacing_config {
    uint32_t struct_size;
    float target_refresh_hz;
    int32_t frame_multiplier;
    float max_added_latency_ms;
    float min_real_fps;
    float smoothing_alpha;
} xime_frame_pacing_config;

typedef struct xime_pacing_decision {
    uint32_t struct_size;
    int32_t should_generate; /* 0 or 1 */
    int32_t generated_frames_to_emit;
    float interpolation_phase;
    double target_interval_ms;
} xime_pacing_decision;

typedef struct xime_glass_config {
    uint32_t struct_size;
    int32_t iterations;
    float radius;
    float downsample_scale;
    float tint_rgba[4];
    float saturation;
    float brightness;
    float noise_intensity;
    float corner_radius;
    float border_rgba[4];
    float border_width;
    float opacity;
} xime_glass_config;

XIME_GRAPHICS_API uint32_t XIME_CALL xime_graphics_abi_version(void) XIME_NOEXCEPT;

/* Create functions set *out to NULL on failure; image-returning functions zero *out. Destroying NULL is allowed. */

/* Pass XIME_GRAPHICS_ABI_VERSION. XIME_ERROR_UNSUPPORTED for a backend this build does not have. */
XIME_GRAPHICS_API xime_status XIME_CALL xime_device_create(uint32_t abi_version, xime_backend backend,
                                                           xime_device** out) XIME_NOEXCEPT;
XIME_GRAPHICS_API void XIME_CALL xime_device_destroy(xime_device* device) XIME_NOEXCEPT;
XIME_GRAPHICS_API xime_status XIME_CALL xime_device_get_capabilities(const xime_device* device,
                                                                     xime_capabilities* out) XIME_NOEXCEPT;

/* pixels: tightly packed RGBA8 of exactly width*height*4 bytes, or NULL with size 0 (contents undefined). */
XIME_GRAPHICS_API xime_status XIME_CALL xime_image_create(xime_device* device, int32_t width, int32_t height,
                                                          const void* pixels, size_t size,
                                                          xime_image* out) XIME_NOEXCEPT;
/* Frees an image from xime_image_create; effect outputs and host textures are left alone. */
XIME_GRAPHICS_API void XIME_CALL xime_image_destroy(xime_device* device, xime_image image) XIME_NOEXCEPT;
/* size must be exactly width*height*4. Slow: waits for the GPU. */
XIME_GRAPHICS_API xime_status XIME_CALL xime_image_read(xime_device* device, xime_image image, void* out,
                                                        size_t size) XIME_NOEXCEPT;

/* Effect outputs are owned by the effect and valid until its next output or its destruction. */

XIME_GRAPHICS_API xime_status XIME_CALL xime_upscaler_create(xime_device* device, int32_t quality,
                                                             xime_upscaler** out) XIME_NOEXCEPT;
XIME_GRAPHICS_API void XIME_CALL xime_upscaler_destroy(xime_upscaler* upscaler) XIME_NOEXCEPT;
XIME_GRAPHICS_API xime_status XIME_CALL xime_upscaler_process(xime_upscaler* upscaler, xime_image source,
                                                              int32_t target_width, int32_t target_height,
                                                              xime_image* out) XIME_NOEXCEPT;
/* Call on a scene cut. */
XIME_GRAPHICS_API xime_status XIME_CALL xime_upscaler_reset_history(xime_upscaler* upscaler) XIME_NOEXCEPT;

XIME_GRAPHICS_API void XIME_CALL xime_frame_pacing_config_init(xime_frame_pacing_config* config) XIME_NOEXCEPT;
/* config may be NULL for defaults. */
XIME_GRAPHICS_API xime_status XIME_CALL xime_frame_generator_create(xime_device* device,
                                                                    const xime_frame_pacing_config* config,
                                                                    xime_frame_generator** out) XIME_NOEXCEPT;
XIME_GRAPHICS_API void XIME_CALL xime_frame_generator_destroy(xime_frame_generator* generator) XIME_NOEXCEPT;
/* motion_vectors and depth may be zero. out_decision may be NULL; otherwise set its struct_size. */
XIME_GRAPHICS_API xime_status XIME_CALL xime_frame_generator_submit(xime_frame_generator* generator,
                                                                    xime_image color, xime_image motion_vectors,
                                                                    xime_image depth,
                                                                    xime_pacing_decision* out_decision) XIME_NOEXCEPT;
/* phase in (0, 1). XIME_ERROR_NOT_READY until two frames of one size have been submitted. */
XIME_GRAPHICS_API xime_status XIME_CALL xime_frame_generator_generate(xime_frame_generator* generator, float phase,
                                                                      xime_image* out) XIME_NOEXCEPT;
XIME_GRAPHICS_API xime_status XIME_CALL xime_frame_generator_reset(xime_frame_generator* generator) XIME_NOEXCEPT;

XIME_GRAPHICS_API void XIME_CALL xime_glass_config_init(xime_glass_config* config) XIME_NOEXCEPT;
XIME_GRAPHICS_API xime_status XIME_CALL xime_glass_create(xime_device* device, const xime_glass_config* config,
                                                          xime_glass** out) XIME_NOEXCEPT;
XIME_GRAPHICS_API void XIME_CALL xime_glass_destroy(xime_glass* glass) XIME_NOEXCEPT;
XIME_GRAPHICS_API xime_status XIME_CALL xime_glass_blur(xime_glass* glass, xime_image source,
                                                        xime_image* out) XIME_NOEXCEPT;
/* Alpha-blends the frosted look of `blurred` over all of `target`. They must differ. */
XIME_GRAPHICS_API xime_status XIME_CALL xime_glass_composite(xime_glass* glass, xime_image blurred,
                                                             xime_image target) XIME_NOEXCEPT;

#ifdef __cplusplus
}
#endif
#endif
