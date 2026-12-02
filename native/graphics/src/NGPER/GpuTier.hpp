#pragma once

// Picks a preset from a GPU name; shared so every backend chooses alike.
#include <XIME/Graphics/NGPER/Quality.hpp>

#include <algorithm>
#include <cctype>
#include <string>

namespace XIME::Graphics::NGPER::Runtime {

    inline std::string toLowerCopy(std::string s) {
        std::transform(s.begin(), s.end(), s.begin(), [](unsigned char c) {
            return static_cast<char>(std::tolower(c));
        });
        return s;
    }

    inline GPUTier classifyGPU(std::string const& renderer, int maxImageSize, bool modern) {
        std::string r = toLowerCopy(renderer);

        // Desktop / high-end discrete & Apple Silicon GPUs
        if (r.find("rtx") != std::string::npos
            || r.find("rx 7") != std::string::npos
            || r.find("rx 6") != std::string::npos
            || r.find("apple m") != std::string::npos
            || r.find("adreno (tm) 7") != std::string::npos
            || r.find("adreno (tm) 8") != std::string::npos
            || r.find("immortalis") != std::string::npos) {
            return GPUTier::Ultra;
        }

        if (r.find("gtx") != std::string::npos
            || r.find("radeon") != std::string::npos
            || r.find("adreno (tm) 6") != std::string::npos
            || r.find("mali-g7") != std::string::npos
            || r.find("mali-g8") != std::string::npos
            || r.find("mali-g9") != std::string::npos
            || r.find("apple gpu") != std::string::npos) {
            return GPUTier::High;
        }

        if (maxImageSize >= 8192 && modern) {
            return GPUTier::High;
        }
        if (maxImageSize >= 4096) {
            return GPUTier::Medium;
        }
        return GPUTier::Low;
    }

    inline QualityPreset presetForTier(GPUTier tier) {
        switch (tier) {
            case GPUTier::Ultra:  return QualityPreset::Ultra;
            case GPUTier::High:   return QualityPreset::Quality;
            case GPUTier::Medium: return QualityPreset::Balanced;
            case GPUTier::Low:    return QualityPreset::Performance;
        }
        return QualityPreset::Balanced;
    }

} // namespace XIME::Graphics::NGPER::Runtime
