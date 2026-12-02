#include <XIME/Graphics/Backends/GLES.hpp>
#include <XIME/Graphics/NGPER/NGPER.hpp>
#include <XIME/Graphics/NGPER/Upscaler.hpp>

#include "Backends.hpp"

namespace XIME::Graphics::NGPER {

    namespace {

        class GlesUpscaler final : public Upscaler {
        public:
            Core::Pipeline pipeline;
            int maxSize = 0;

            Image process(Image source, int targetWidth, int targetHeight) override {
                if (!source || targetWidth <= 0 || targetHeight <= 0 || targetWidth > maxSize || targetHeight > maxSize)
                    return {};
                GLuint out = pipeline.process(RHI::GLES::texture(source), source.width, source.height, targetWidth, targetHeight);
                return out ? Image{out, pipeline.getOutputWidth(), pipeline.getOutputHeight()} : Image{};
            }

            void resetHistory() override { pipeline.resetTemporalHistory(); }
        };

    } // namespace

} // namespace XIME::Graphics::NGPER

namespace XIME::Graphics::RHI::Detail {

    std::unique_ptr<NGPER::Upscaler> createGlesUpscaler(Device& device,
                                                        std::optional<NGPER::Runtime::QualityPreset> preset) {
        using namespace NGPER;
        auto upscaler = std::make_unique<GlesUpscaler>();
        upscaler->maxSize = device.capabilities().maxImageSize;
        auto config = preset ? Core::PipelineConfig::fromPreset(*preset) : Core::PipelineConfig::autoDetect();
        if (!upscaler->pipeline.init(config)) return nullptr;
        return upscaler;
    }

} // namespace XIME::Graphics::RHI::Detail
