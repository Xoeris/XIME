#include "VulkanDevice.hpp"

#include "Backends.hpp"
#include "Blur/GlassPlan.hpp"
#include "glass_composite.push.h"
#include "glass_downsample.push.h"
#include "glass_upsample.push.h"

#include <cstring>
#include <vector>

namespace XIME::Graphics::Blur {

    using XIME::Graphics::Image;
    using XIME::Graphics::RHI::Vulkan::Pipeline;
    using XIME::Graphics::RHI::Vulkan::VulkanDevice;

    namespace {

        constexpr std::uint32_t kDownsampleSpirv[] =
#include "glass_downsample.spv.inc"
            ;
        constexpr std::uint32_t kUpsampleSpirv[] =
#include "glass_upsample.spv.inc"
            ;
        constexpr std::uint32_t kCompositeSpirv[] =
#include "glass_composite.spv.inc"
            ;

        class VulkanGlassEffect final : public GlassEffect {
        public:
            VulkanGlassEffect(VulkanDevice& device, GlassConfig const& config)
                : m_device(device), m_config(sanitizeConfig(config)) {}

            ~VulkanGlassEffect() override {
                destroyTargets();
                m_device.destroyPipeline(m_downsample);
                m_device.destroyPipeline(m_upsample);
                m_device.destroyPipeline(m_composite);
            }

            bool init() {
                return m_device.createPipeline(kDownsampleSpirv, sizeof(GlassDownsamplePush), false, m_downsample)
                    && m_device.createPipeline(kUpsampleSpirv, sizeof(GlassUpsamplePush), false, m_upsample)
                    && m_device.createPipeline(kCompositeSpirv, sizeof(GlassCompositePush), true, m_composite);
            }

            Image blur(Image source) override {
                if (!source || !ensureTargets(source.width, source.height)) return {};

                Image current = source;
                for (Image const& target : m_targets) {
                    GlassDownsamplePush const push{{0.5f / static_cast<float>(current.width),
                                                    0.5f / static_cast<float>(current.height)},
                                                   m_config.radius};
                    if (!m_device.draw(m_downsample, {&current, 1}, target, &push)) return {};
                    current = target;
                }
                for (size_t i = m_targets.size() - 1; i > 0; --i) {
                    Image const target = m_targets[i - 1];
                    GlassUpsamplePush const push{{0.5f / static_cast<float>(target.width),
                                                  0.5f / static_cast<float>(target.height)},
                                                 m_config.radius};
                    if (!m_device.draw(m_upsample, {&m_targets[i], 1}, target, &push)) return {};
                }
                return m_device.flush() ? m_targets.front() : Image{};
            }

            bool composite(Image blurred, Image target) override {
                GlassCompositePush push{};
                std::memcpy(push.u_tintColor, &m_config.tintColor, sizeof(push.u_tintColor));
                push.u_saturation = m_config.saturation;
                push.u_brightness = m_config.brightness;
                push.u_noiseIntensity = m_config.noiseIntensity;
                push.u_size[0] = static_cast<float>(target.width);
                push.u_size[1] = static_cast<float>(target.height);
                push.u_cornerRadius = m_config.cornerRadius;
                std::memcpy(push.u_borderColor, &m_config.borderColor, sizeof(push.u_borderColor));
                push.u_borderWidth = m_config.borderWidth;
                push.u_opacity = m_config.opacity;
                return m_device.draw(m_composite, {&blurred, 1}, target, &push) && m_device.flush();
            }

        private:
            bool ensureTargets(int width, int height) {
                if (!m_targets.empty() && width == m_width && height == m_height) return true;
                destroyTargets();
                for (auto const& [w, h] : glassLevels(m_config, width, height)) {
                    Image const target = m_device.createTarget(w, h);
                    if (!target) {
                        destroyTargets();
                        return false;
                    }
                    m_targets.push_back(target);
                }
                m_width = width;
                m_height = height;
                return true;
            }

            void destroyTargets() {
                for (Image const& target : m_targets) m_device.destroyTarget(target);
                m_targets.clear();
            }

            VulkanDevice& m_device;
            GlassConfig m_config;
            Pipeline m_downsample, m_upsample, m_composite;
            std::vector<Image> m_targets;
            int m_width = 0, m_height = 0;
        };

    } // namespace

} // namespace XIME::Graphics::Blur

namespace XIME::Graphics::RHI::Detail {

    std::unique_ptr<XIME::Graphics::Blur::GlassEffect> createVulkanGlass(Device& device,
                                                                       XIME::Graphics::Blur::GlassConfig const& config) {
        auto effect = std::make_unique<XIME::Graphics::Blur::VulkanGlassEffect>(
            static_cast<RHI::Vulkan::VulkanDevice&>(device), config);
        if (!effect->init()) return nullptr;
        return effect;
    }

} // namespace XIME::Graphics::RHI::Detail
