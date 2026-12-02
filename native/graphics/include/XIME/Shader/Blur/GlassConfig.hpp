#pragma once

#include <XIME/Graphics/Types.hpp>

namespace XIME::Graphics::Blur {

    /**
     * Configuration parameters for the XIME Glass Blur Pipeline.
     * Designed for real-time frosted glass / acrylic UI backdrops.
     */
    struct GlassConfig {
        /// Number of Dual Kawase downsample/upsample passes (clamped to 1..6).
        int iterations = 3;

        /// Blur kernel spread / texel offset multiplier (>= 0.0).
        float radius = 2.0f;

        /// Initial resolution scale relative to the source texture (0.1..1.0).
        float downsampleScale = 0.5f;

        /// Glass tint color (RGB) and tint blend strength (A).
        XIME::Graphics::Color4F tintColor = {1.0f, 1.0f, 1.0f, 0.14f};

        /// Color saturation / vibrancy multiplier (1.0 = neutral, >1.0 = vibrant).
        float saturation = 1.15f;

        /// Luminance / brightness multiplier (1.0 = neutral).
        float brightness = 1.0f;

        /// Subtle procedural grain intensity to reduce 8-bit banding (0.0 = off).
        float noiseIntensity = 0.015f;

        /// Rounded-rectangle corner radius in points/pixels for SDF clipping (0.0 = sharp).
        float cornerRadius = 0.0f;

        /// Rim / edge specular highlight color (RGBA).
        XIME::Graphics::Color4F borderColor = {1.0f, 1.0f, 1.0f, 0.25f};

        /// Rim / edge border width in points/pixels (0.0 = disabled).
        float borderWidth = 0.0f;

        /// Master output opacity (0.0..1.0).
        float opacity = 1.0f;
    };

} // namespace XIME::Graphics::Blur

namespace XIME::Shader {

    namespace Blur = XIME::Graphics::Blur; // the name before the move; see Migration-Compatibility.md

} // namespace XIME::Shader
