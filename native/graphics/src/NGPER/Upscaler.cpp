#include "Backends.hpp"

namespace XIME::Graphics::NGPER {

    std::unique_ptr<Upscaler> createUpscaler(Device& device, std::optional<Runtime::QualityPreset> preset) {
        switch (device.capabilities().backend) {
            case Backend::OpenGLES: return RHI::Detail::createGlesUpscaler(device, preset);
#ifdef XIME_HAS_VULKAN
            case Backend::Vulkan: return RHI::Detail::createVulkanUpscaler(device, preset);
#endif
            default: return nullptr;
        }
    }

} // namespace XIME::Graphics::NGPER
