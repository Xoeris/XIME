#pragma once

/*
 * Vulkan interop: run XIME on the host's device and exchange images without copying.
 *
 * XIME submits its own command buffers to the queue you give it and does not wait for them. Because it uses your
 * queue, ordering needs no semaphores:
 *   - work you submitted before an effect call is visible to it;
 *   - work you submit after the call sees its output (XIME ends each submission with a barrier).
 * A queue may only be used by one thread at a time: call XIME on the thread that submits to it, or lock around both.
 *
 * Images must be VK_FORMAT_R8G8B8A8_UNORM, 2D, one mip and layer, and in VK_IMAGE_LAYOUT_GENERAL whenever XIME
 * uses them (XIME's own outputs stay in that layout; leave them in it).
 */
#include <XIME/Graphics/Device.hpp>

#include <vulkan/vulkan_core.h>

#include <memory>
#include <string>

namespace XIME::Graphics::RHI::Vulkan {

    /// Handles you own. They must outlive the XIME device. `queueFamily` must support graphics.
    struct HostDevice {
        VkInstance instance = VK_NULL_HANDLE;
        VkPhysicalDevice physicalDevice = VK_NULL_HANDLE;
        VkDevice device = VK_NULL_HANDLE;
        VkQueue queue = VK_NULL_HANDLE;
        std::uint32_t queueFamily = 0;
    };

    /// A XIME device on your Vulkan device. nullptr on failure; `error` then says why.
    std::unique_ptr<Device> createDevice(HostDevice const& host, std::string* error = nullptr);

    /**
     * Wraps your image. The view needs usage SAMPLED, plus COLOR_ATTACHMENT if XIME draws into it (glass composite)
     * and TRANSFER_SRC if you call readImage on it. Keep image and view alive until Device::destroyImage returns for
     * the wrapper (it waits for XIME's pending work) or the device is destroyed. Invalid on bad arguments.
     */
    Image importImage(Device& device, VkImage image, VkImageView view, int width, int height);

    struct NativeImage {
        VkImage image = VK_NULL_HANDLE;
        VkImageView view = VK_NULL_HANDLE;
    };

    /**
     * The Vulkan objects behind an image, such as an effect output; null if unknown. Effect outputs are overwritten
     * by the effect's next call and may be recreated if the size changes, so use them before then.
     */
    NativeImage nativeImage(Device& device, Image image);

} // namespace XIME::Graphics::RHI::Vulkan

namespace XIME::Graphics {

    namespace Vulkan = RHI::Vulkan; // the name before the move; see Migration-Compatibility.md

} // namespace XIME::Graphics
