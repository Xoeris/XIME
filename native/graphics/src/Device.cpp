#include "Backends.hpp"

namespace XIME::Graphics {

    std::unique_ptr<Device> Device::create(Backend backend, std::string* error) {
        if (backend == Backend::OpenGLES) return RHI::Detail::createGlesDevice(error);
#ifdef XIME_HAS_VULKAN
        if (backend == Backend::Vulkan) return RHI::Detail::createVulkanDevice(error);
#endif
        if (error) *error = "backend not available in this build";
        return nullptr;
    }

} // namespace XIME::Graphics
