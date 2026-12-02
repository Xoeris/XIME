#include <XIME/Graphics/NGPER/Runtime/HardwareDetection.hpp>

#include "NGPER/GpuTier.hpp"

#include <algorithm>
#include <cctype>
#include <cstdio>

using namespace XIME::Graphics::RHI::GLES;

namespace XIME::Graphics::NGPER::Runtime {

    namespace {

        std::string safeGLString(GLenum name) {
            auto const* str = reinterpret_cast<char const*>(glGetString(name));
            return str ? std::string(str) : std::string();
        }

        bool hasExtension(std::string const& extList, char const* needle) {
            return extList.find(needle) != std::string::npos;
        }

    } // namespace

    HardwareInfo HardwareDetection::detect() {
        HardwareInfo info;
        info.vendor = safeGLString(GL_VENDOR);
        info.renderer = safeGLString(GL_RENDERER);
        info.glVersion = safeGLString(GL_VERSION);
        info.isGLES = info.glVersion.find("OpenGL ES") != std::string::npos;

        // Parse major.minor version from GL_VERSION string
        int maj = 0, min = 0;
        for (size_t i = 0; i < info.glVersion.size(); ++i) {
            if (std::isdigit(static_cast<unsigned char>(info.glVersion[i]))) {
                if (std::sscanf(info.glVersion.c_str() + i, "%d.%d", &maj, &min) == 2) {
                    info.glMajor = maj;
                    info.glMinor = min;
                    break;
                }
            }
        }

        glGetIntegerv(GL_MAX_TEXTURE_SIZE, &info.maxTextureSize);
        glGetIntegerv(GL_MAX_COMBINED_TEXTURE_IMAGE_UNITS, &info.maxTextureUnits);

        std::string extensions = safeGLString(GL_EXTENSIONS);
        info.supportsNPOT = (info.glMajor >= 3)
            || hasExtension(extensions, "GL_OES_texture_npot")
            || hasExtension(extensions, "GL_ARB_texture_non_power_of_two");

        info.supportsFloatTextures = (info.glMajor >= 3)
            || hasExtension(extensions, "GL_OES_texture_float")
            || hasExtension(extensions, "GL_ARB_texture_float");

        info.supportsHalfFloatTextures = (info.glMajor >= 3)
            || hasExtension(extensions, "GL_OES_texture_half_float")
            || hasExtension(extensions, "GL_ARB_half_float_pixel");

        info.tier = classifyGPU(info.renderer, info.maxTextureSize, info.glMajor >= 3);
        info.recommendedPreset = presetForTier(info.tier);
        return info;
    }

    HardwareInfo const& HardwareDetection::getCached() {
        static HardwareInfo s_cached = detect();
        return s_cached;
    }

    char const* HardwareDetection::tierToString(GPUTier tier) noexcept {
        switch (tier) {
            case GPUTier::Low:    return "Low";
            case GPUTier::Medium: return "Medium";
            case GPUTier::High:   return "High";
            case GPUTier::Ultra:  return "Ultra";
        }
        return "Unknown";
    }

    char const* HardwareDetection::presetToString(QualityPreset preset) noexcept {
        switch (preset) {
            case QualityPreset::Performance: return "Performance";
            case QualityPreset::Balanced:    return "Balanced";
            case QualityPreset::Quality:     return "Quality";
            case QualityPreset::Ultra:       return "Ultra";
        }
        return "Balanced";
    }

} // namespace XIME::Graphics::NGPER::Runtime
