#pragma once

#include <XIME/Graphics/GL.hpp>
#include <XIME/Export.hpp>
#include <XIME/Graphics/NGPER/Quality.hpp>

#include <string>

namespace XIME::Graphics::NGPER::Runtime {

    struct HardwareInfo {
        std::string vendor;
        std::string renderer;
        std::string glVersion;
        int glMajor = 2;
        int glMinor = 0;
        bool isGLES = false;
        int maxTextureSize = 2048;
        int maxTextureUnits = 8;
        bool supportsNPOT = true;
        bool supportsFloatTextures = false;
        bool supportsHalfFloatTextures = false;
        GPUTier tier = GPUTier::Medium;
        QualityPreset recommendedPreset = QualityPreset::Balanced;
    };

    /**
     * XIME.Graphics.NGPER.Runtime.HardwareDetection
     *
     * Queries active OpenGL / OpenGL ES capabilities and classifies the GPU
     * to recommend optimal NGPER pipeline presets.
     */
    class XIME_DLL HardwareDetection {
    public:
        /// Query the active OpenGL context and return detected hardware info.
        static HardwareInfo detect();

        /// Return a cached HardwareInfo (detects once on first call).
        static HardwareInfo const& getCached();

        /// Convert GPUTier to a readable string.
        static char const* tierToString(GPUTier tier) noexcept;

        /// Convert QualityPreset to a readable string.
        static char const* presetToString(QualityPreset preset) noexcept;
    };

} // namespace XIME::Graphics::NGPER::Runtime
