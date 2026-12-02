#pragma once

#include <XIME/Export.hpp>
#include <XIME/Graphics/NGPER/Configs.hpp>
#include <XIME/Graphics/NGPER/Runtime/GPUAcceleration.hpp>

namespace XIME::Graphics::NGPER::Resolution {

    /**
     * XIME.Graphics.NGPER.Resolution.Upscaling
     *
     * Edge-Adaptive Spatial Upscaler (EASU / directional Lanczos-inspired)
     * that reconstructs smooth diagonal contours when scaling up to native display resolution.
     */
    class XIME_DLL Upscaling {
    public:
        Upscaling() = default;
        ~Upscaling();

        Upscaling(Upscaling const&) = delete;
        Upscaling& operator=(Upscaling const&) = delete;

        bool init(UpscalingConfig const& config = {});
        void shutdown();
        bool isInitialized() const noexcept { return m_program != nullptr; }

        void setConfig(UpscalingConfig const& config);
        UpscalingConfig const& getConfig() const noexcept { return m_config; }

        /// Upscale sourceTexture (sourceW x sourceH) to (targetW x targetH).
        GLuint process(
            GLuint sourceTexture,
            int sourceWidth,
            int sourceHeight,
            int targetWidth,
            int targetHeight
        );

        Runtime::RenderTarget const& getOutputTarget() const noexcept { return m_target; }

    private:
        UpscalingConfig m_config;
        XIME::Graphics::RHI::GLES::Program* m_program = nullptr;
        GLint m_srcTexelSizeLoc = -1;
        GLint m_srcSizeLoc = -1;
        GLint m_edgeStrengthLoc = -1;
        GLint m_antiRingingLoc = -1;
        Runtime::RenderTarget m_target;
    };

} // namespace XIME::Graphics::NGPER::Resolution
