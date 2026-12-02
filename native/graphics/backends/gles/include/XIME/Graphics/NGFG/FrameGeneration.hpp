#pragma once

#include <XIME/Export.hpp>
#include <XIME/Graphics/NGFG/Configs.hpp>
#include <XIME/Graphics/NGFG/OpticalFlow.hpp>
#include <XIME/Graphics/NGFG/MotionEstimation.hpp>
#include <XIME/Graphics/NGFG/FrameInterpolation.hpp>
#include <XIME/Graphics/NGFG/FramePacing.hpp>

namespace XIME::Graphics::NGFG {

    /**
     * Input frame descriptor submitted by the game or NGPER output stage.
     * Supports optional engine motion vectors and depth buffers.
     */
    struct FrameInput {
        GLuint colorTexture = 0;
        int width = 0;
        int height = 0;
        GLuint motionVectorTexture = 0; ///< Optional game-provided motion vectors
        GLuint depthTexture = 0;        ///< Optional depth buffer for occlusion sorting
    };

    /**
     * XIME.Graphics.NGFG.FrameGeneration
     *
     * Top-level Next-Graphics Frame Generation orchestrator.
     * Coordinates OpticalFlow, MotionEstimation, FrameInterpolation, and FramePacing
     * to synthesize latency-aware intermediate frames between rendered game frames.
     */
    class XIME_DLL FrameGeneration {
    public:
        FrameGeneration() = default;
        ~FrameGeneration();

        FrameGeneration(FrameGeneration const&) = delete;
        FrameGeneration& operator=(FrameGeneration const&) = delete;

        bool init(FrameGenerationConfig const& config = {});
        void shutdown();
        bool isInitialized() const noexcept { return m_initialized; }

        void setConfig(FrameGenerationConfig const& config);
        FrameGenerationConfig const& getConfig() const noexcept { return m_config; }

        /// Reset temporal frame history and pacing state (e.g., on scene switch).
        void reset();

        /**
         * Submit a newly rendered real frame (e.g., native game frame or NGPER output).
         * Updates temporal frame history, computes optical flow + motion estimation,
         * and returns the latency-aware PacingDecision.
         */
        PacingDecision submitFrame(FrameInput const& input);

        /**
         * Generate an intermediate display frame between the previous and current
         * submitted frames at normalized phase t in (0.0, 1.0).
         *
         * @return Synthesized intermediate GL texture handle, or 0 if unavailable.
         */
        GLuint generateIntermediateFrame(float t = 0.5f);

        /// Accessors for pipeline outputs and telemetry
        GLuint getLastGeneratedTexture() const noexcept { return m_lastGeneratedTexture; }
        GLuint getMotionFieldTexture() const noexcept { return m_motionTexture; }
        PacingMetrics const& getPacingMetrics() const noexcept { return m_framePacing.getMetrics(); }

    private:
        bool copyTextureToTarget(GLuint srcTexture, FrameTarget& dst, int width, int height);

        FrameGenerationConfig m_config;
        bool m_initialized = false;

        OpticalFlow m_opticalFlow;
        MotionEstimation m_motionEstimation;
        FrameInterpolation m_frameInterpolation;
        FramePacing m_framePacing;

        XIME::Graphics::RHI::GLES::Program* m_copyProgram = nullptr;

        // Ping-pong storage for previous & current submitted real frames
        FrameTarget m_frameHistory[2];
        int m_currIndex = 0;
        bool m_hasPrevFrame = false;
        bool m_hasCurrFrame = false;

        GLuint m_lastDepthTexture = 0;
        GLuint m_motionTexture = 0;
        GLuint m_lastGeneratedTexture = 0;
    };

} // namespace XIME::Graphics::NGFG
