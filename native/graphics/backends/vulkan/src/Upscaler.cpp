// NGPER on Vulkan. The pass order and sizes mirror backends/gles/src/Graphics/NGPER (test_vulkan compares them).
#include "Pass.hpp"

#include "Backends.hpp"
#include "NGPER/GpuTier.hpp"
#include "Sanitize.hpp"

#include "ngper_accumulate.push.h"
#include "ngper_detail.push.h"
#include "ngper_downsample.push.h"
#include "ngper_edge.push.h"
#include "ngper_enhance.push.h"
#include "ngper_geometry.push.h"
#include "ngper_motion.push.h"
#include "ngper_reconstruct.push.h"
#include "ngper_texture.push.h"
#include "ngper_upscale.push.h"

#include <algorithm>
#include <cmath>

namespace XIME::Graphics::NGPER {

    namespace {

        using RHI::Vulkan::Shader;
        using RHI::Vulkan::Target;
        using RHI::Vulkan::VulkanDevice;

        constexpr std::uint32_t kDownsample[] =
#include "ngper_downsample.spv.inc"
            ;
        constexpr std::uint32_t kUpscale[] =
#include "ngper_upscale.spv.inc"
            ;
        constexpr std::uint32_t kReconstruct[] =
#include "ngper_reconstruct.spv.inc"
            ;
        constexpr std::uint32_t kMotion[] =
#include "ngper_motion.spv.inc"
            ;
        constexpr std::uint32_t kAccumulate[] =
#include "ngper_accumulate.spv.inc"
            ;
        constexpr std::uint32_t kEdge[] =
#include "ngper_edge.spv.inc"
            ;
        constexpr std::uint32_t kTexture[] =
#include "ngper_texture.spv.inc"
            ;
        constexpr std::uint32_t kGeometry[] =
#include "ngper_geometry.spv.inc"
            ;
        constexpr std::uint32_t kDetail[] =
#include "ngper_detail.spv.inc"
            ;
        constexpr std::uint32_t kEnhance[] =
#include "ngper_enhance.spv.inc"
            ;

        float inverse(int value) { return 1.0f / static_cast<float>(value); }

        // A shader and its own output image.
        struct Stage {
            Shader shader;
            Target target;
            explicit Stage(VulkanDevice& device) : shader(device), target(device) {}
        };

        class VulkanUpscaler final : public Upscaler {
        public:
            VulkanUpscaler(VulkanDevice& device, Core::PipelineConfig config)
                : m_owner(device), m_config(config), m_down(device), m_up(device), m_reconstruct(device), m_motion(device), m_edge(device),
                  m_texture(device), m_geometry(device), m_detail(device), m_enhance(device), m_accumulate(device),
                  m_history{Target(device), Target(device)} {
                m_config.downsampling = sanitize(config.downsampling);
                m_config.upscaling = sanitize(config.upscaling);
                m_config.resolutionReconstruction = sanitize(config.resolutionReconstruction);
                m_config.motionEstimation = sanitize(config.motionEstimation);
                m_config.frameAccumulation = sanitize(config.frameAccumulation);
                m_config.edgeReconstruction = sanitize(config.edgeReconstruction);
                m_config.textureReconstruction = sanitize(config.textureReconstruction);
                m_config.geometryReconstruction = sanitize(config.geometryReconstruction);
                m_config.detailSynthesis = sanitize(config.detailSynthesis);
                m_config.imageEnhancement = sanitize(config.imageEnhancement);
            }

            bool init() {
                return m_down.shader.init(kDownsample, sizeof(NgperDownsamplePush))
                    && m_up.shader.init(kUpscale, sizeof(NgperUpscalePush))
                    && m_reconstruct.shader.init(kReconstruct, sizeof(NgperReconstructPush))
                    && m_motion.shader.init(kMotion, sizeof(NgperMotionPush))
                    && m_accumulate.init(kAccumulate, sizeof(NgperAccumulatePush))
                    && m_edge.shader.init(kEdge, sizeof(NgperEdgePush))
                    && m_texture.shader.init(kTexture, sizeof(NgperTexturePush))
                    && m_geometry.shader.init(kGeometry, sizeof(NgperGeometryPush))
                    && m_detail.shader.init(kDetail, sizeof(NgperDetailPush))
                    && m_enhance.shader.init(kEnhance, sizeof(NgperEnhancePush));
            }

            Image process(Image source, int targetWidth, int targetHeight) override {
                if (!m_owner.holds(source) || targetWidth <= 0 || targetHeight <= 0) return {};
                Image current = source;

                // As on OpenGL ES, a pass that fails is skipped.
                auto run = [&](Stage& stage, int width, int height, std::initializer_list<Image> inputs, auto const& push) {
                    if (stage.target.resize(width, height) && stage.shader.draw(inputs, stage.target.image(), push)) {
                        current = stage.target.image();
                        return true;
                    }
                    return false;
                };

                auto const& c = m_config;
                if (c.enableDownsampling && c.downsampling.scale < 0.999f) {
                    int const w = std::max(2, static_cast<int>(std::round(current.width * c.downsampling.scale)));
                    int const h = std::max(2, static_cast<int>(std::round(current.height * c.downsampling.scale)));
                    NgperDownsamplePush const push{{inverse(current.width), inverse(current.height)},
                                                   c.downsampling.karisAverage ? 1.0f : 0.0f};
                    run(m_down, w, h, {current}, push);
                }
                if (c.enableUpscaling && (current.width != targetWidth || current.height != targetHeight)) {
                    NgperUpscalePush const push{{inverse(current.width), inverse(current.height)},
                                                {static_cast<float>(current.width), static_cast<float>(current.height)},
                                                c.upscaling.edgeAdaptiveStrength, c.upscaling.antiRinging};
                    run(m_up, targetWidth, targetHeight, {current}, push);
                }
                int const w = current.width, h = current.height;
                float const tx = inverse(w), ty = inverse(h);
                if (c.enableResolutionReconstruction) {
                    NgperReconstructPush const push{{tx, ty}, c.resolutionReconstruction.detailRecovery,
                                                    c.resolutionReconstruction.edgePreservation, 0.0f};
                    run(m_reconstruct, w, h, {current, Image{}}, push);
                }
                if (c.enableTemporal) accumulate(current);
                if (c.enableEdgeReconstruction) {
                    auto const& e = c.edgeReconstruction;
                    run(m_edge, w, h, {current},
                        NgperEdgePush{{tx, ty}, e.edgeThreshold, e.spanMax, e.subpixelBlend});
                }
                if (c.enableTextureReconstruction) {
                    auto const& t = c.textureReconstruction;
                    run(m_texture, w, h, {current}, NgperTexturePush{{tx, ty}, t.strength, t.anisotropy});
                }
                if (c.enableGeometryReconstruction) {
                    auto const& g = c.geometryReconstruction;
                    run(m_geometry, w, h, {current}, NgperGeometryPush{{tx, ty}, g.contourStrength, g.curvatureWeight});
                }
                if (c.enableDetailSynthesis) {
                    auto const& d = c.detailSynthesis;
                    run(m_detail, w, h, {current},
                        NgperDetailPush{{tx, ty}, {static_cast<float>(w), static_cast<float>(h)}, d.strength, d.frequency,
                                        d.flatSuppression});
                }
                if (c.enableImageEnhancement) {
                    auto const& e = c.imageEnhancement;
                    run(m_enhance, w, h, {current},
                        NgperEnhancePush{{tx, ty}, e.sharpness, e.localContrast, e.vibrancy, e.exposure});
                }
                return m_owner.flush() ? current : Image{};
            }

            void resetHistory() override { m_hasHistory = false; }

        private:
            // Motion estimation against the previous accumulated frame, then temporal accumulation.
            void accumulate(Image& current) {
                int const w = current.width, h = current.height;
                Image const previous = m_hasHistory ? m_history[1 - m_write].image() : Image{};
                Image motion;
                if (previous) {
                    auto const& m = m_config.motionEstimation;
                    int const mw = std::max(2, static_cast<int>(std::round(w * m.fieldScale)));
                    int const mh = std::max(2, static_cast<int>(std::round(h * m.fieldScale)));
                    NgperMotionPush const push{{inverse(w), inverse(h)}, m.maxDisplacement, m.regularization};
                    if (m_motion.target.resize(mw, mh)
                        && m_motion.shader.draw({current, previous}, m_motion.target.image(), push))
                        motion = m_motion.target.image();
                }

                Image const last = m_history[0].image();
                if (last.width != w || last.height != h) m_hasHistory = false;
                if (!m_history[0].resize(w, h) || !m_history[1].resize(w, h)) return;

                auto const& a = m_config.frameAccumulation;
                NgperAccumulatePush const push{{inverse(w), inverse(h)}, a.historyWeight, a.varianceGamma,
                                               a.maxDisplacement, m_hasHistory ? 1.0f : 0.0f, motion ? 1.0f : 0.0f};
                Image const history = m_hasHistory ? m_history[1 - m_write].image() : Image{};
                Image const target = m_history[m_write].image();
                if (!m_accumulate.draw({current, history, motion}, target, push)) return;
                current = target;
                m_hasHistory = true;
                m_write = 1 - m_write;
            }

            VulkanDevice& m_owner;
            Core::PipelineConfig m_config;
            Stage m_down, m_up, m_reconstruct, m_motion, m_edge, m_texture, m_geometry, m_detail, m_enhance;
            Shader m_accumulate;
            Target m_history[2];
            bool m_hasHistory = false;
            int m_write = 0;
        };

    } // namespace

} // namespace XIME::Graphics::NGPER

namespace XIME::Graphics::RHI::Detail {

    std::unique_ptr<NGPER::Upscaler> createVulkanUpscaler(Device& device,
                                                          std::optional<NGPER::Runtime::QualityPreset> preset) {
        auto& vulkan = static_cast<RHI::Vulkan::VulkanDevice&>(device);
        if (!preset) {
            auto const& c = device.capabilities();
            preset = NGPER::Runtime::presetForTier(
                NGPER::Runtime::classifyGPU(c.deviceName, c.maxImageSize, true));
        }
        auto upscaler = std::make_unique<NGPER::VulkanUpscaler>(vulkan, NGPER::Core::PipelineConfig::fromPreset(*preset));
        if (!upscaler->init()) return nullptr;
        return upscaler;
    }

} // namespace XIME::Graphics::RHI::Detail
