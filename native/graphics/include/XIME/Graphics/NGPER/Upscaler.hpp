#pragma once

#include <XIME/Graphics/Device.hpp>
#include <XIME/Graphics/NGPER/Quality.hpp>

#include <memory>
#include <optional>

namespace XIME::Graphics::NGPER {

    /// The NGPER pipeline, independent of the graphics backend.
    class Upscaler {
    public:
        virtual ~Upscaler() = default;

        /**
         * Returns an image owned by the upscaler, valid until the next call or its destruction.
         * Invalid on bad arguments or failure. Uses earlier frames: call resetHistory() on a scene cut.
         */
        virtual Image process(Image source, int targetWidth, int targetHeight) = 0;
        virtual void resetHistory() = 0;
    };

    /// Without a preset, one is chosen from the detected hardware. nullptr on failure.
    std::unique_ptr<Upscaler> createUpscaler(Device& device, std::optional<Runtime::QualityPreset> preset = {});

} // namespace XIME::Graphics::NGPER
