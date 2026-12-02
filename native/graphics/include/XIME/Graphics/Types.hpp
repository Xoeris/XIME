#pragma once

#include <cstdint>

namespace XIME::Graphics::RHI {

    enum class Backend {
        OpenGLES,
        Vulkan,
    };

} // namespace XIME::Graphics::RHI

namespace XIME::Graphics::Resources {

    /**
     * An RGBA8 2D image living on the GPU. `handle` is opaque and only meaningful to the device that made it
     * (backend interop headers under XIME/Graphics/Backends can translate it).
     */
    struct Image {
        std::uint64_t handle = 0;
        int width = 0;
        int height = 0;

        explicit operator bool() const noexcept { return handle != 0 && width > 0 && height > 0; }
    };

} // namespace XIME::Graphics::Resources

namespace XIME::Graphics {

    // The names these had before they moved; see Migration-Compatibility.md.
    using RHI::Backend;
    using Resources::Image;

    struct Color4F {
        float r = 0.0f, g = 0.0f, b = 0.0f, a = 0.0f;
    };

} // namespace XIME::Graphics
