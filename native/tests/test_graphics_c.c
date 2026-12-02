/* The graphics C ABI from a plain C11 consumer. EGL only provides the context. */
#include <XIME/xime_graphics.h>

#include "egl_context.h"

#include <stdio.h>
#include <stdlib.h>
#include <string.h>
#include <time.h>

static int failures = 0;
static void check(int ok, const char* what) {
    printf("%s %s\n", ok ? "ok  " : "FAIL", what);
    if (!ok) ++failures;
}

#define SIZE 64

static int is_colour(xime_device* device, xime_image image, int r, int g, int b, int tolerance) {
    if (image.width <= 0 || image.height <= 0) return 0;
    size_t const size = (size_t)image.width * (size_t)image.height * 4;
    unsigned char* p = malloc(size);
    int ok = p != NULL && xime_image_read(device, image, p, size) == XIME_OK;
    for (size_t i = 0; ok && i < size; i += 4)
        ok = abs(p[i] - r) <= tolerance && abs(p[i + 1] - g) <= tolerance && abs(p[i + 2] - b) <= tolerance;
    free(p);
    return ok;
}

_Static_assert(sizeof(xime_image) == 16 && sizeof(xime_frame_pacing_config) == 24 && sizeof(xime_pacing_decision) == 24
                   && sizeof(xime_glass_config) == 72, "update the .NET structs");

int main(void) {
    xime_device* device = NULL;
    check(xime_graphics_abi_version() == XIME_GRAPHICS_ABI_VERSION, "ABI version");
    check(xime_device_create(XIME_GRAPHICS_ABI_VERSION, XIME_BACKEND_OPENGL_ES, &device) == XIME_ERROR_BACKEND
              && device == NULL, "no context is a backend error");
    if (!initContext(SIZE)) {
        puts("SKIP: no EGL OpenGL ES context");
        return 77;
    }
    check(xime_device_create(1u << 16, XIME_BACKEND_OPENGL_ES, &device) == XIME_ERROR_ABI_MISMATCH, "ABI mismatch");
    xime_status const vulkan = xime_device_create(XIME_GRAPHICS_ABI_VERSION, XIME_BACKEND_VULKAN, &device);
    check(vulkan == XIME_OK || vulkan == XIME_ERROR_BACKEND || vulkan == XIME_ERROR_UNSUPPORTED, "Vulkan device");
    if (vulkan == XIME_OK) {
        xime_upscaler* none_up = NULL;
        xime_frame_generator* none_gen = NULL;
        xime_glass* glass = NULL;
        xime_image a, b;
        check(xime_upscaler_create(device, XIME_QUALITY_AUTO, &none_up) == XIME_OK
                  && xime_frame_generator_create(device, NULL, &none_gen) == XIME_OK, "NGPER and NGFG on Vulkan");
        xime_upscaler_destroy(none_up);
        xime_frame_generator_destroy(none_gen);
        check(xime_image_create(device, 32, 32, NULL, 0, &a) == XIME_OK && xime_glass_create(device, NULL, &glass) == XIME_OK
                  && xime_glass_blur(glass, a, &b) == XIME_OK && xime_glass_composite(glass, b, a) == XIME_OK,
              "glass on Vulkan");
        xime_glass_destroy(glass);
        xime_device_destroy(device);
        device = NULL;
    }
    check(xime_device_create(XIME_GRAPHICS_ABI_VERSION, 42, &device) == XIME_ERROR_INVALID_ARGUMENT, "unknown backend");
    check(xime_device_create(XIME_GRAPHICS_ABI_VERSION, XIME_BACKEND_OPENGL_ES, &device) == XIME_OK, "device");
    if (!device) return 1;

    xime_capabilities caps = {0};
    check(xime_device_get_capabilities(device, &caps) == XIME_ERROR_INVALID_ARGUMENT, "struct_size is required");
    caps.struct_size = sizeof(caps);
    check(xime_device_get_capabilities(device, &caps) == XIME_OK && caps.max_image_size >= 2048
              && strlen(caps.device_name) > 0, "capabilities");
    printf("     %s | %s\n", caps.device_name, caps.api_version);

    static unsigned char pixels[SIZE * SIZE * 4];
    for (size_t i = 0; i < sizeof(pixels); i += 4) {
        pixels[i] = 102; pixels[i + 1] = 153; pixels[i + 2] = 51; pixels[i + 3] = 255;
    }
    xime_image source, bad, none = {0, 0, 0};
    check(xime_image_create(device, SIZE, SIZE, pixels, sizeof(pixels), &source) == XIME_OK
              && is_colour(device, source, 102, 153, 51, 0), "image round trip");
    check(xime_image_create(device, SIZE, SIZE, pixels, 4, &bad) == XIME_ERROR_INVALID_ARGUMENT && bad.handle == 0
              && xime_image_create(device, 0, 1, NULL, 0, &bad) == XIME_ERROR_INVALID_ARGUMENT
              && xime_image_read(device, source, pixels, 4) == XIME_ERROR_INVALID_ARGUMENT, "bad image arguments");

    xime_upscaler* upscaler = NULL;
    xime_image out;
    check(xime_upscaler_create(device, 9, &upscaler) == XIME_ERROR_INVALID_ARGUMENT && upscaler == NULL, "bad preset");
    check(xime_upscaler_create(device, XIME_QUALITY_AUTO, &upscaler) == XIME_OK, "upscaler");
    check(xime_upscaler_process(upscaler, source, 128, 96, &out) == XIME_OK && out.width == 128 && out.height == 96
              && is_colour(device, out, 102, 153, 51, 24), "upscale");
    check(xime_upscaler_process(upscaler, none, 128, 96, &out) == XIME_ERROR_INVALID_ARGUMENT && out.handle == 0,
          "upscale rejects no image");
    check(xime_upscaler_reset_history(upscaler) == XIME_OK, "reset history");

    xime_frame_pacing_config pacing;
    xime_frame_pacing_config_init(&pacing);
    check(pacing.struct_size == sizeof(pacing) && pacing.frame_multiplier == 2, "pacing defaults");
    xime_frame_generator* generator = NULL;
    check(xime_frame_generator_create(device, &pacing, &generator) == XIME_OK, "frame generator");
    check(xime_frame_generator_generate(generator, 0.5f, &out) == XIME_ERROR_NOT_READY, "not ready");
    xime_pacing_decision decision = {sizeof(decision), 0, 0, 0, 0};
    xime_frame_generator_submit(generator, source, none, none, NULL);
    struct timespec const frame = {0, 33000000};
    nanosleep(&frame, NULL);
    check(xime_frame_generator_submit(generator, source, none, none, &decision) == XIME_OK && decision.should_generate,
          "pacing");
    check(xime_frame_generator_generate(generator, 0.5f, &out) == XIME_OK && is_colour(device, out, 102, 153, 51, 6),
          "generated frame");
    check(xime_frame_generator_generate(generator, 1.0f, &out) == XIME_ERROR_INVALID_ARGUMENT, "bad phase");
    check(xime_frame_generator_reset(generator) == XIME_OK
              && xime_frame_generator_generate(generator, 0.5f, &out) == XIME_ERROR_NOT_READY, "reset");

    xime_glass_config config;
    xime_glass_config_init(&config);
    config.tint_rgba[0] = 1.0f; config.tint_rgba[1] = 0.0f; config.tint_rgba[2] = 0.0f; config.tint_rgba[3] = 1.0f;
    config.noise_intensity = 0.0f;
    xime_glass* glass = NULL;
    xime_image target;
    memset(pixels, 0, sizeof(pixels));
    check(xime_glass_create(device, &config, &glass) == XIME_OK, "glass");
    check(xime_glass_blur(glass, source, &out) == XIME_OK, "blur");
    check(xime_image_create(device, SIZE, SIZE, pixels, sizeof(pixels), &target) == XIME_OK
              && xime_glass_composite(glass, out, target) == XIME_OK && !is_colour(device, target, 0, 0, 0, 8),
          "composite");
    check(xime_glass_composite(glass, out, out) == XIME_ERROR_INVALID_ARGUMENT, "composite needs two images");

    xime_glass_destroy(glass);
    xime_frame_generator_destroy(generator);
    xime_upscaler_destroy(upscaler);
    xime_image_destroy(device, target);
    xime_image_destroy(device, source);
    xime_device_destroy(device);
    xime_device_destroy(NULL);
    xime_upscaler_destroy(NULL);
    printf("%d failure(s)\n", failures);
    return failures == 0 ? 0 : 1;
}
