#include "Backends.hpp"

namespace XIME::Graphics::NGFG {

    std::unique_ptr<FrameGenerator> createFrameGenerator(Device& device, FramePacingConfig const& pacing) {
        switch (device.capabilities().backend) {
            case Backend::OpenGLES: return RHI::Detail::createGlesFrameGenerator(device, pacing);
#ifdef XIME_HAS_VULKAN
            case Backend::Vulkan: return RHI::Detail::createVulkanFrameGenerator(device, pacing);
#endif
            default: return nullptr;
        }
    }

} // namespace XIME::Graphics::NGFG
