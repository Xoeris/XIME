#pragma once

#include <XIME/Graphics/Device.hpp>
#include <XIME/Shader/Blur/GlassConfig.hpp>

#include <memory>

namespace XIME::Graphics::Blur {

    /// Frosted glass, independent of the graphics backend.
    class GlassEffect {
    public:
        virtual ~GlassEffect() = default;

        /// The blurred source, at downsampled size. Owned by the effect, valid until the next blur().
        virtual XIME::Graphics::Image blur(XIME::Graphics::Image source) = 0;

        /// Alpha-blends the frosted glass look of `blurred` over the whole of `target`.
        virtual bool composite(XIME::Graphics::Image blurred, XIME::Graphics::Image target) = 0;
    };

    /// nullptr on failure.
    std::unique_ptr<GlassEffect> createGlassEffect(XIME::Graphics::Device& device, GlassConfig const& config = {});

} // namespace XIME::Graphics::Blur

namespace XIME::Shader {

    namespace Blur = XIME::Graphics::Blur; // the name before the move; see Migration-Compatibility.md

} // namespace XIME::Shader
