#include <XIME/xime_graphics.h>

#include <XIME/Graphics/Graphics.hpp>

#include <cstdio>
#include <new>

using namespace XIME::Graphics;
using XIME::Graphics::Blur::GlassConfig;
using XIME::Graphics::Blur::GlassEffect;

struct xime_device {
    std::unique_ptr<Device> impl;
};
struct xime_upscaler {
    std::unique_ptr<NGPER::Upscaler> impl;
    int maxSize;
};
struct xime_frame_generator {
    std::unique_ptr<NGFG::FrameGenerator> impl;
};
struct xime_glass {
    std::unique_ptr<GlassEffect> impl;
};

namespace {

    // No C++ exception may cross the C boundary.
    template <class F>
    xime_status guarded(F&& body) noexcept {
        try {
            return body();
        } catch (std::bad_alloc const&) {
            return XIME_ERROR_OUT_OF_MEMORY;
        } catch (...) {
            return XIME_ERROR_BACKEND;
        }
    }

    Image toImage(xime_image i) { return {i.handle, i.width, i.height}; }
    xime_image toC(Image i) { return {i.handle, i.width, i.height}; }

    xime_status output(Image image, xime_image* out) {
        if (!image) return XIME_ERROR_BACKEND;
        *out = toC(image);
        return XIME_OK;
    }

    // Wraps a freshly created C++ object in its C handle.
    template <class Handle, class Impl, class... Rest>
    xime_status wrap(std::unique_ptr<Impl> impl, Handle** out, Rest... rest) {
        if (!impl) return XIME_ERROR_BACKEND;
        *out = new Handle{std::move(impl), rest...};
        return XIME_OK;
    }

} // namespace

extern "C" {

uint32_t XIME_CALL xime_graphics_abi_version(void) noexcept { return XIME_GRAPHICS_ABI_VERSION; }

xime_status XIME_CALL xime_device_create(uint32_t abi_version, xime_backend backend, xime_device** out) noexcept {
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = nullptr;
    if ((abi_version >> 16) != XIME_GRAPHICS_ABI_VERSION_MAJOR || (abi_version & 0xffffu) > XIME_GRAPHICS_ABI_VERSION_MINOR)
        return XIME_ERROR_ABI_MISMATCH;
    if (backend != XIME_BACKEND_OPENGL_ES && backend != XIME_BACKEND_VULKAN) return XIME_ERROR_INVALID_ARGUMENT;
#ifndef XIME_HAS_VULKAN
    if (backend == XIME_BACKEND_VULKAN) return XIME_ERROR_UNSUPPORTED;
#endif
    return guarded([&] {
        return wrap(Device::create(backend == XIME_BACKEND_VULKAN ? Backend::Vulkan : Backend::OpenGLES), out);
    });
}

void XIME_CALL xime_device_destroy(xime_device* device) noexcept { delete device; }

xime_status XIME_CALL xime_device_get_capabilities(const xime_device* device, xime_capabilities* out) noexcept {
    if (!device || !out || out->struct_size < sizeof(*out)) return XIME_ERROR_INVALID_ARGUMENT;
    Capabilities const& c = device->impl->capabilities();
    out->backend = c.backend == Backend::Vulkan ? XIME_BACKEND_VULKAN : XIME_BACKEND_OPENGL_ES;
    out->max_image_size = c.maxImageSize;
    std::snprintf(out->device_name, sizeof(out->device_name), "%s", c.deviceName.c_str());
    std::snprintf(out->api_version, sizeof(out->api_version), "%s", c.apiVersion.c_str());
    return XIME_OK;
}

xime_status XIME_CALL xime_image_create(xime_device* device, int32_t width, int32_t height, const void* pixels,
                                        size_t size, xime_image* out) noexcept {
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = {};
    if (!device || width <= 0 || height <= 0) return XIME_ERROR_INVALID_ARGUMENT;
    int const max = device->impl->capabilities().maxImageSize;
    if (width > max || height > max) return XIME_ERROR_INVALID_ARGUMENT;
    size_t const expected = static_cast<size_t>(width) * static_cast<size_t>(height) * 4;
    if (pixels ? size != expected : size != 0) return XIME_ERROR_INVALID_ARGUMENT;
    return guarded([&] {
        return output(device->impl->createImage(width, height, {static_cast<std::uint8_t const*>(pixels), size}), out);
    });
}

void XIME_CALL xime_image_destroy(xime_device* device, xime_image image) noexcept {
    if (device) guarded([&] { device->impl->destroyImage(toImage(image)); return XIME_OK; });
}

xime_status XIME_CALL xime_image_read(xime_device* device, xime_image image, void* out, size_t size) noexcept {
    if (!device || !out || !toImage(image)
        || size != static_cast<size_t>(image.width) * static_cast<size_t>(image.height) * 4)
        return XIME_ERROR_INVALID_ARGUMENT;
    return guarded([&] {
        return device->impl->readImage(toImage(image), {static_cast<std::uint8_t*>(out), size}) ? XIME_OK
                                                                                               : XIME_ERROR_BACKEND;
    });
}

xime_status XIME_CALL xime_upscaler_create(xime_device* device, int32_t quality, xime_upscaler** out) noexcept {
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = nullptr;
    if (!device || quality < XIME_QUALITY_AUTO || quality > XIME_QUALITY_ULTRA) return XIME_ERROR_INVALID_ARGUMENT;
    return guarded([&] {
        using Preset = NGPER::Runtime::QualityPreset;
        std::optional<Preset> preset;
        if (quality != XIME_QUALITY_AUTO) preset = static_cast<Preset>(quality);
        return wrap(NGPER::createUpscaler(*device->impl, preset), out, device->impl->capabilities().maxImageSize);
    });
}

void XIME_CALL xime_upscaler_destroy(xime_upscaler* upscaler) noexcept { delete upscaler; }

xime_status XIME_CALL xime_upscaler_process(xime_upscaler* upscaler, xime_image source, int32_t target_width,
                                            int32_t target_height, xime_image* out) noexcept {
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = {};
    if (!upscaler || !toImage(source) || target_width <= 0 || target_height <= 0 || target_width > upscaler->maxSize
        || target_height > upscaler->maxSize)
        return XIME_ERROR_INVALID_ARGUMENT;
    return guarded([&] { return output(upscaler->impl->process(toImage(source), target_width, target_height), out); });
}

xime_status XIME_CALL xime_upscaler_reset_history(xime_upscaler* upscaler) noexcept {
    if (!upscaler) return XIME_ERROR_INVALID_ARGUMENT;
    return guarded([&] { upscaler->impl->resetHistory(); return XIME_OK; });
}

void XIME_CALL xime_frame_pacing_config_init(xime_frame_pacing_config* config) noexcept {
    if (!config) return;
    NGFG::FramePacingConfig const d;
    *config = {sizeof(*config), d.targetRefreshHz, d.frameMultiplier, d.maxAddedLatencyMs, d.minRealFPS,
               d.smoothingAlpha};
}

xime_status XIME_CALL xime_frame_generator_create(xime_device* device, const xime_frame_pacing_config* config,
                                                  xime_frame_generator** out) noexcept {
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = nullptr;
    if (!device || (config && config->struct_size < sizeof(*config))) return XIME_ERROR_INVALID_ARGUMENT;
    return guarded([&] {
        NGFG::FramePacingConfig pacing;
        if (config)
            pacing = {config->target_refresh_hz, config->frame_multiplier, config->max_added_latency_ms,
                      config->min_real_fps, config->smoothing_alpha};
        return wrap(NGFG::createFrameGenerator(*device->impl, pacing), out);
    });
}

void XIME_CALL xime_frame_generator_destroy(xime_frame_generator* generator) noexcept { delete generator; }

xime_status XIME_CALL xime_frame_generator_submit(xime_frame_generator* generator, xime_image color,
                                                  xime_image motion_vectors, xime_image depth,
                                                  xime_pacing_decision* out_decision) noexcept {
    if (!generator || !toImage(color) || (out_decision && out_decision->struct_size < sizeof(*out_decision)))
        return XIME_ERROR_INVALID_ARGUMENT;
    return guarded([&] {
        auto const d = generator->impl->submit({toImage(color), toImage(motion_vectors), toImage(depth)});
        if (out_decision)
            *out_decision = {out_decision->struct_size, d.shouldGenerate ? 1 : 0, d.generatedFramesToEmit,
                             d.interpolationPhase, d.targetIntervalMs};
        return XIME_OK;
    });
}

xime_status XIME_CALL xime_frame_generator_generate(xime_frame_generator* generator, float phase,
                                                    xime_image* out) noexcept {
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = {};
    if (!generator || !(phase > 0.0f && phase < 1.0f)) return XIME_ERROR_INVALID_ARGUMENT;
    return guarded([&] {
        Image const image = generator->impl->generate(phase);
        if (!image) return XIME_ERROR_NOT_READY;
        *out = toC(image);
        return XIME_OK;
    });
}

xime_status XIME_CALL xime_frame_generator_reset(xime_frame_generator* generator) noexcept {
    if (!generator) return XIME_ERROR_INVALID_ARGUMENT;
    return guarded([&] { generator->impl->reset(); return XIME_OK; });
}

void XIME_CALL xime_glass_config_init(xime_glass_config* config) noexcept {
    if (!config) return;
    GlassConfig const d;
    *config = {sizeof(*config), d.iterations, d.radius, d.downsampleScale,
               {d.tintColor.r, d.tintColor.g, d.tintColor.b, d.tintColor.a}, d.saturation, d.brightness,
               d.noiseIntensity, d.cornerRadius,
               {d.borderColor.r, d.borderColor.g, d.borderColor.b, d.borderColor.a}, d.borderWidth, d.opacity};
}

xime_status XIME_CALL xime_glass_create(xime_device* device, const xime_glass_config* config,
                                        xime_glass** out) noexcept {
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = nullptr;
    if (!device || (config && config->struct_size < sizeof(*config))) return XIME_ERROR_INVALID_ARGUMENT;
    return guarded([&] {
        GlassConfig c;
        if (config) {
            float const* t = config->tint_rgba;
            float const* b = config->border_rgba;
            c = {config->iterations, config->radius, config->downsample_scale, {t[0], t[1], t[2], t[3]},
                 config->saturation, config->brightness, config->noise_intensity, config->corner_radius,
                 {b[0], b[1], b[2], b[3]}, config->border_width, config->opacity};
        }
        return wrap(XIME::Graphics::Blur::createGlassEffect(*device->impl, c), out);
    });
}

void XIME_CALL xime_glass_destroy(xime_glass* glass) noexcept { delete glass; }

xime_status XIME_CALL xime_glass_blur(xime_glass* glass, xime_image source, xime_image* out) noexcept {
    if (!out) return XIME_ERROR_INVALID_ARGUMENT;
    *out = {};
    if (!glass || !toImage(source)) return XIME_ERROR_INVALID_ARGUMENT;
    return guarded([&] { return output(glass->impl->blur(toImage(source)), out); });
}

xime_status XIME_CALL xime_glass_composite(xime_glass* glass, xime_image blurred, xime_image target) noexcept {
    if (!glass || !toImage(blurred) || !toImage(target) || blurred.handle == target.handle)
        return XIME_ERROR_INVALID_ARGUMENT;
    return guarded([&] {
        return glass->impl->composite(toImage(blurred), toImage(target)) ? XIME_OK : XIME_ERROR_BACKEND;
    });
}

}  // extern "C"
