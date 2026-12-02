#pragma once

#include <XIME/Graphics/Types.hpp>

#include <cstdint>
#include <memory>
#include <span>
#include <string>

namespace XIME::Graphics::RHI {

    using Resources::Image;

    struct Capabilities {
        Backend backend = Backend::OpenGLES;
        std::string deviceName;
        std::string apiVersion;
        int maxImageSize = 0;
    };

    /**
     * Access to one graphics backend. Use a device, its images and the effects made from it on one thread.
     * Destroy effects before their device.
     *
     * OpenGL ES: the host creates the context, which must be current for every call, including destructors.
     * Vulkan: XIME creates its own instance and device; images are exchanged through createImage and readImage.
     */
    class Device {
    public:
        /// nullptr if the backend is unsupported or unusable; `error` then says why.
        static std::unique_ptr<Device> create(Backend backend, std::string* error = nullptr);

        virtual ~Device() = default;
        Device(Device const&) = delete;
        Device& operator=(Device const&) = delete;

        virtual Capabilities const& capabilities() const noexcept = 0;

        /**
         * `pixels` is tightly packed RGBA8, first row at texture coordinate v = 0, either empty (contents
         * undefined) or exactly width * height * 4 bytes. Returns an invalid Image on bad arguments or failure.
         */
        virtual Image createImage(int width, int height, std::span<std::uint8_t const> pixels = {}) = 0;

        /// Frees an image made by createImage. Effect outputs and imported images are left alone.
        virtual void destroyImage(Image image) = 0;

        /// Copies an image back; `out` must be exactly width * height * 4 bytes. Slow: it waits for the GPU.
        virtual bool readImage(Image image, std::span<std::uint8_t> out) = 0;

    protected:
        Device() = default;
    };

} // namespace XIME::Graphics::RHI

namespace XIME::Graphics {

    // The names these had before they moved; see Migration-Compatibility.md.
    using RHI::Capabilities;
    using RHI::Device;

} // namespace XIME::Graphics
