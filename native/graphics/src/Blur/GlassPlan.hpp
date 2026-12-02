#pragma once

// Backend-independent glass decisions, shared so the backends cannot drift apart.
#include <XIME/Shader/Blur/GlassConfig.hpp>

#include <algorithm>
#include <cmath>
#include <utility>
#include <vector>

namespace XIME::Graphics::Blur {

    inline GlassConfig sanitizeConfig(GlassConfig cfg) {
        cfg.iterations = std::clamp(cfg.iterations, 1, 6);
        cfg.radius = std::max(0.0f, cfg.radius);
        cfg.downsampleScale = std::clamp(cfg.downsampleScale, 0.1f, 1.0f);
        cfg.saturation = std::max(0.0f, cfg.saturation);
        cfg.brightness = std::max(0.0f, cfg.brightness);
        cfg.noiseIntensity = std::max(0.0f, cfg.noiseIntensity);
        cfg.cornerRadius = std::max(0.0f, cfg.cornerRadius);
        cfg.borderWidth = std::max(0.0f, cfg.borderWidth);
        cfg.opacity = std::clamp(cfg.opacity, 0.0f, 1.0f);
        return cfg;
    }

    /// Dual Kawase pyramid sizes, largest first. `config` must be sanitized.
    inline std::vector<std::pair<int, int>> glassLevels(GlassConfig const& config, int sourceWidth, int sourceHeight) {
        int w = std::max(2, static_cast<int>(std::round(sourceWidth * config.downsampleScale)));
        int h = std::max(2, static_cast<int>(std::round(sourceHeight * config.downsampleScale)));
        std::vector<std::pair<int, int>> levels;
        for (int i = 0; i <= config.iterations; ++i) {
            levels.emplace_back(w, h);
            w = std::max(2, w / 2);
            h = std::max(2, h / 2);
        }
        return levels;
    }

} // namespace XIME::Graphics::Blur
