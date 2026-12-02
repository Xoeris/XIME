#include "Backends.hpp"

namespace XIME::Graphics::Blur {

    std::unique_ptr<GlassEffect> createGlassEffect(XIME::Graphics::Device& device, GlassConfig const& config) {
        namespace Detail = XIME::Graphics::RHI::Detail;
        switch (device.capabilities().backend) {
            case XIME::Graphics::Backend::OpenGLES: return XIME::Graphics::RHI::Detail::createGlesGlass(device, config);
#ifdef XIME_HAS_VULKAN
            case XIME::Graphics::Backend::Vulkan: return XIME::Graphics::RHI::Detail::createVulkanGlass(device, config);
#endif
            default: return nullptr;
        }
    }

} // namespace XIME::Graphics::Blur
