#include <XIME/Graphics/Backends/GLES.hpp>
#include <XIME/Graphics/NGFG/FrameGenerator.hpp>
#include <XIME/Graphics/NGFG/NGFG.hpp>

#include "Backends.hpp"

namespace XIME::Graphics::NGFG {

    namespace {

        class GlesFrameGenerator final : public FrameGenerator {
        public:
            FrameGeneration generation;
            int width = 0, height = 0;

            PacingDecision submit(Frame const& frame) override {
                if (!frame.color) return {};
                width = frame.color.width;
                height = frame.color.height;
                return generation.submitFrame({
                    .colorTexture = RHI::GLES::texture(frame.color),
                    .width = width,
                    .height = height,
                    .motionVectorTexture = RHI::GLES::texture(frame.motionVectors),
                    .depthTexture = RHI::GLES::texture(frame.depth),
                });
            }

            Image generate(float t) override {
                if (!(t > 0.0f && t < 1.0f)) return {};
                GLuint out = generation.generateIntermediateFrame(t);
                return out ? Image{out, width, height} : Image{};
            }

            void reset() override { generation.reset(); }
        };

    } // namespace

} // namespace XIME::Graphics::NGFG

namespace XIME::Graphics::RHI::Detail {

    std::unique_ptr<NGFG::FrameGenerator> createGlesFrameGenerator(Device& device, NGFG::FramePacingConfig const& pacing) {
        using namespace NGFG;
        auto generator = std::make_unique<GlesFrameGenerator>();
        FrameGenerationConfig config;
        config.framePacing = pacing;
        if (!generator->generation.init(config)) return nullptr;
        return generator;
    }

} // namespace XIME::Graphics::RHI::Detail
