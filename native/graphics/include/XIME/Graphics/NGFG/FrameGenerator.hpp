#pragma once

#include <XIME/Graphics/Device.hpp>
#include <XIME/Graphics/NGFG/FramePacing.hpp>

#include <memory>

namespace XIME::Graphics::NGFG {

    /// A newly rendered real frame. Motion vectors and depth are optional.
    struct Frame {
        Image color;
        Image motionVectors;
        Image depth;
    };

    /// NGFG frame generation, independent of the graphics backend.
    class FrameGenerator {
    public:
        virtual ~FrameGenerator() = default;

        /// Records a real frame and says whether to generate one now.
        virtual PacingDecision submit(Frame const& frame) = 0;

        /**
         * A frame between the last two submitted ones, at phase t in (0, 1). Owned by the generator, valid
         * until the next call or its destruction. Invalid until two frames of one size have been submitted.
         */
        virtual Image generate(float t = 0.5f) = 0;
        virtual void reset() = 0;
    };

    /// nullptr on failure.
    std::unique_ptr<FrameGenerator> createFrameGenerator(Device& device, FramePacingConfig const& pacing = {});

} // namespace XIME::Graphics::NGFG
