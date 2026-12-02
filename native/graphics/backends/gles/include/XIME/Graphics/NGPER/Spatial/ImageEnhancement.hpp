#pragma once

#include <XIME/Export.hpp>
#include <XIME/Graphics/NGPER/Configs.hpp>
#include <XIME/Graphics/NGPER/Runtime/GPUAcceleration.hpp>

namespace XIME::Graphics::NGPER::Spatial {

    /**
     * XIME.Graphics.NGPER.Spatial.ImageEnhancement
     *
     * Robust Contrast-Adaptive Sharpening (RCAS-inspired) + micro-contrast & vibrancy pass.
     */
    class XIME_DLL ImageEnhancement {
    public:
        ImageEnhancement() = default;
        ~ImageEnhancement();

        ImageEnhancement(ImageEnhancement const&) = delete;
        ImageEnhancement& operator=(ImageEnhancement const&) = delete;

        bool init(ImageEnhancementConfig const& config = {});
        void shutdown();
        bool isInitialized() const noexcept { return m_program != nullptr; }

        void setConfig(ImageEnhancementConfig const& config);
        ImageEnhancementConfig const& getConfig() const noexcept { return m_config; }

        GLuint process(GLuint sourceTexture, int width, int height);

        Runtime::RenderTarget const& getOutputTarget() const noexcept { return m_target; }

    private:
        ImageEnhancementConfig m_config;
        XIME::Graphics::RHI::GLES::Program* m_program = nullptr;
        GLint m_texelSizeLoc = -1;
        GLint m_sharpnessLoc = -1;
        GLint m_localContrastLoc = -1;
        GLint m_vibrancyLoc = -1;
        GLint m_exposureLoc = -1;
        Runtime::RenderTarget m_target;
    };

} // namespace XIME::Graphics::NGPER::Spatial
