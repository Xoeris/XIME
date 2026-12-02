// NGFG on Vulkan. Mirrors backends/gles/src/Graphics/NGFG (test_vulkan compares them).
#include "Pass.hpp"

#include "Backends.hpp"
#include "Sanitize.hpp"

#include "ngfg_flow.push.h"
#include "ngfg_interpolate.push.h"
#include "ngfg_motion.push.h"

#include <algorithm>
#include <cmath>

namespace XIME::Graphics::NGFG {

    namespace {

        using RHI::Vulkan::Shader;
        using RHI::Vulkan::Target;
        using RHI::Vulkan::VulkanDevice;

        constexpr std::uint32_t kCopy[] =
#include "ngfg_copy.spv.inc"
            ;
        constexpr std::uint32_t kFlow[] =
#include "ngfg_flow.spv.inc"
            ;
        constexpr std::uint32_t kMotion[] =
#include "ngfg_motion.spv.inc"
            ;
        constexpr std::uint32_t kInterpolate[] =
#include "ngfg_interpolate.spv.inc"
            ;

        float inverse(int value) { return 1.0f / static_cast<float>(value); }

        class VulkanFrameGenerator final : public FrameGenerator {
        public:
            VulkanFrameGenerator(VulkanDevice& device, FramePacingConfig const& pacing)
                : m_device(device), m_copy(device), m_flow(device), m_refine(device), m_interpolate(device),
                  m_frames{Target(device), Target(device)}, m_forward(device), m_backward(device), m_motionTarget(device),
                  m_output(device) {
                m_pacing.init(pacing);
            }

            bool init() {
                return m_copy.init(kCopy, 0) && m_flow.init(kFlow, sizeof(NgfgFlowPush))
                    && m_refine.init(kMotion, sizeof(NgfgMotionPush))
                    && m_interpolate.init(kInterpolate, sizeof(NgfgInterpolatePush));
            }

            PacingDecision submit(Frame const& frame) override {
                PacingDecision decision;
                Image const color = frame.color;
                if (!m_device.holds(color)) return decision;

                int next = m_hasCurrent ? 1 - m_current : 0;
                Image const last = m_frames[m_current].image();
                if (m_hasCurrent && (last.width != color.width || last.height != color.height)) {
                    m_hasPrevious = m_hasCurrent = false;
                    next = 0;
                }
                // The host may overwrite its image after this call, so keep a copy.
                if (!m_frames[next].resize(color.width, color.height) || !m_copy.copy(color, m_frames[next].image()))
                    return decision;

                if (m_hasCurrent) m_hasPrevious = true;
                m_current = next;
                m_hasCurrent = true;
                m_depth = m_device.holds(frame.depth) ? frame.depth : Image{};

                decision = m_pacing.onRealFramePresented();
                m_motion = {};
                if (m_hasPrevious && decision.shouldGenerate)
                    estimateMotion(m_device.holds(frame.motionVectors) ? frame.motionVectors : Image{});
                return m_device.flush() ? decision : PacingDecision{};
            }

            Image generate(float t) override {
                if (!(t > 0.0f && t < 1.0f) || !m_hasPrevious || !m_hasCurrent) return {};
                Image const previous = m_frames[1 - m_current].image(), current = m_frames[m_current].image();
                if (!m_output.resize(current.width, current.height)) return {};
                Image const motion = m_device.holds(m_motion) ? m_motion : Image{};
                Image const depth = m_device.holds(m_depth) ? m_depth : Image{};
                auto const& c = m_interpolationConfig;
                NgfgInterpolatePush const push{{inverse(current.width), inverse(current.height)}, c.maxDisplacement, t,
                                               c.occlusionSensitivity, c.ghostingSuppression, motion ? 1.0f : 0.0f,
                                               depth ? 1.0f : 0.0f};
                if (!m_interpolate.draw({previous, current, motion, depth}, m_output.image(), push) || !m_device.flush())
                    return {};
                m_pacing.onGeneratedFramePresented();
                return m_output.image();
            }

            void reset() override {
                m_hasPrevious = m_hasCurrent = false;
                m_motion = {};
                m_pacing.reset();
            }

        private:
            // Optical flow in both directions, then fusion with engine motion vectors and depth.
            void estimateMotion(Image engineMotion) {
                Image const previous = m_frames[1 - m_current].image(), current = m_frames[m_current].image();
                auto const& f = m_flowConfig;
                int const w = std::max(2, static_cast<int>(std::round(current.width * f.fieldScale)));
                int const h = std::max(2, static_cast<int>(std::round(current.height * f.fieldScale)));
                NgfgFlowPush const flow{{inverse(current.width), inverse(current.height)}, f.maxDisplacement,
                                        f.regularization, m_depth ? 1.0f : 0.0f};
                if (!m_forward.resize(w, h) || !m_backward.resize(w, h)
                    || !m_flow.draw({previous, current, m_depth}, m_forward.image(), flow)
                    || !m_flow.draw({current, previous, m_depth}, m_backward.image(), flow)) {
                    m_motion = engineMotion;
                    return;
                }
                auto const& m = m_motionConfig;
                NgfgMotionPush const push{{inverse(w), inverse(h)}, m.engineVectorTrust, m.spatialSmoothing,
                                          m.depthSensitivity, engineMotion ? 1.0f : 0.0f, m_depth ? 1.0f : 0.0f};
                if (m_motionTarget.resize(w, h)
                    && m_refine.draw({m_forward.image(), m_backward.image(), engineMotion, m_depth},
                                     m_motionTarget.image(), push))
                    m_motion = m_motionTarget.image();
            }

            VulkanDevice& m_device;
            Shader m_copy, m_flow, m_refine, m_interpolate;
            Target m_frames[2], m_forward, m_backward, m_motionTarget, m_output;
            OpticalFlowConfig const m_flowConfig = sanitize(OpticalFlowConfig{});
            MotionEstimationConfig const m_motionConfig = sanitize(MotionEstimationConfig{});
            FrameInterpolationConfig const m_interpolationConfig = sanitize(FrameInterpolationConfig{});
            FramePacing m_pacing;
            Image m_motion, m_depth;
            int m_current = 0;
            bool m_hasPrevious = false, m_hasCurrent = false;
        };

    } // namespace

} // namespace XIME::Graphics::NGFG

namespace XIME::Graphics::RHI::Detail {

    std::unique_ptr<NGFG::FrameGenerator> createVulkanFrameGenerator(Device& device,
                                                                     NGFG::FramePacingConfig const& pacing) {
        auto generator = std::make_unique<NGFG::VulkanFrameGenerator>(static_cast<RHI::Vulkan::VulkanDevice&>(device), pacing);
        if (!generator->init()) return nullptr;
        return generator;
    }

} // namespace XIME::Graphics::RHI::Detail
