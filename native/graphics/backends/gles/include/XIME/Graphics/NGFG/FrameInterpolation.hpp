#pragma once

#include <XIME/Export.hpp>
#include <XIME/Graphics/NGFG/Configs.hpp>
#include <XIME/Graphics/NGFG/OpticalFlow.hpp>

namespace XIME::Graphics::NGFG {

    /**
     * XIME.Graphics.NGFG.FrameInterpolation
     *
     * Bidirectional motion-compensated intermediate frame synthesizer.
     * Generates an intermediate display frame at normalized phase t in (0, 1)
     * between prevTexture (t = 0) and currTexture (t = 1).
     */
    class XIME_DLL FrameInterpolation {
    public:
        FrameInterpolation() = default;
        ~FrameInterpolation();

        FrameInterpolation(FrameInterpolation const&) = delete;
        FrameInterpolation& operator=(FrameInterpolation const&) = delete;

        bool init(FrameInterpolationConfig const& config = {});
        void shutdown();
        bool isInitialized() const noexcept { return m_program != nullptr; }

        void setConfig(FrameInterpolationConfig const& config);
        FrameInterpolationConfig const& getConfig() const noexcept { return m_config; }

        /**
         * Synthesize an intermediate frame at normalized timestamp t in (0.0, 1.0).
         *
         * @return Synthesized intermediate GL texture handle, or 0 on failure.
         */
        GLuint interpolate(
            GLuint prevTexture,
            GLuint currTexture,
            GLuint motionTexture,
            int width,
            int height,
            float t = 0.5f,
            GLuint depthTexture = 0
        );

        FrameTarget const& getOutputTarget() const noexcept { return m_outputTarget; }

    private:
        FrameInterpolationConfig m_config;
        XIME::Graphics::RHI::GLES::Program* m_program = nullptr;
        GLint m_texelSizeLoc = -1;
        GLint m_maxDispLoc = -1;
        GLint m_phaseLoc = -1;
        GLint m_occlusionSensLoc = -1;
        GLint m_ghostingSuppLoc = -1;
        GLint m_hasMotionLoc = -1;
        GLint m_hasDepthLoc = -1;

        FrameTarget m_outputTarget;
    };

} // namespace XIME::Graphics::NGFG
