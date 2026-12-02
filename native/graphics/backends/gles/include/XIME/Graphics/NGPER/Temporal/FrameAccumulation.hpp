#pragma once

#include <XIME/Export.hpp>
#include <XIME/Graphics/NGPER/Configs.hpp>
#include <XIME/Graphics/NGPER/Runtime/GPUAcceleration.hpp>

namespace XIME::Graphics::NGPER::Temporal {

    /**
     * XIME.Graphics.NGPER.Temporal.FrameAccumulation
     *
     * Temporal reprojection & neighborhood-clamped frame accumulation (TAA-style)
     * with ping-pong history buffers and disocclusion rejection.
     */
    class XIME_DLL FrameAccumulation {
    public:
        FrameAccumulation() = default;
        ~FrameAccumulation();

        FrameAccumulation(FrameAccumulation const&) = delete;
        FrameAccumulation& operator=(FrameAccumulation const&) = delete;

        bool init(FrameAccumulationConfig const& config = {});
        void shutdown();
        bool isInitialized() const noexcept { return m_program != nullptr; }

        /// Clear accumulated history (e.g., on scene transition or resize).
        void resetHistory();

        void setConfig(FrameAccumulationConfig const& config);
        FrameAccumulationConfig const& getConfig() const noexcept { return m_config; }

        /// Accumulate currentTexture with motion-reprojected history.
        GLuint process(
            GLuint currentTexture,
            GLuint motionTexture,
            int width,
            int height
        );

        /// Returns the previous accumulated frame texture (0 if no history yet).
        GLuint getPreviousFrameTexture() const noexcept;

        Runtime::RenderTarget const& getOutputTarget() const noexcept;

    private:
        FrameAccumulationConfig m_config;
        XIME::Graphics::RHI::GLES::Program* m_program = nullptr;
        GLint m_texelSizeLoc = -1;
        GLint m_historyWeightLoc = -1;
        GLint m_varianceGammaLoc = -1;
        GLint m_maxDispLoc = -1;
        GLint m_hasHistoryLoc = -1;
        GLint m_hasMotionLoc = -1;

        Runtime::RenderTarget m_history[2];
        int m_writeIndex = 0;
        bool m_hasHistory = false;
    };

} // namespace XIME::Graphics::NGPER::Temporal
