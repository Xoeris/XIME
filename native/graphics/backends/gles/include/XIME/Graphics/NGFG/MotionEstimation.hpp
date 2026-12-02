#pragma once

#include <XIME/Export.hpp>
#include <XIME/Graphics/NGFG/Configs.hpp>
#include <XIME/Graphics/NGFG/OpticalFlow.hpp>

namespace XIME::Graphics::NGFG {

    /**
     * XIME.Graphics.NGFG.MotionEstimation
     *
     * Refines and fuses optical flow, optional engine motion vectors, and optional
     * depth buffers into a clean, occlusion-aware motion field for FrameInterpolation.
     */
    class XIME_DLL MotionEstimation {
    public:
        MotionEstimation() = default;
        ~MotionEstimation();

        MotionEstimation(MotionEstimation const&) = delete;
        MotionEstimation& operator=(MotionEstimation const&) = delete;

        bool init(MotionEstimationConfig const& config = {});
        void shutdown();
        bool isInitialized() const noexcept { return m_program != nullptr; }

        void setConfig(MotionEstimationConfig const& config);
        MotionEstimationConfig const& getConfig() const noexcept { return m_config; }

        /**
         * Fuse forward/backward optical flow with optional game motion vectors and depth buffer.
         *
         * @return Refined motion field texture (RG = motion, B = disocclusion/confidence).
         */
        GLuint estimate(
            GLuint forwardFlowTexture,
            GLuint backwardFlowTexture,
            int width,
            int height,
            GLuint engineMotionTexture = 0,
            GLuint depthTexture = 0
        );

        FrameTarget const& getMotionTarget() const noexcept { return m_motionTarget; }

    private:
        MotionEstimationConfig m_config;
        XIME::Graphics::RHI::GLES::Program* m_program = nullptr;
        GLint m_texelSizeLoc = -1;
        GLint m_engineTrustLoc = -1;
        GLint m_spatialSmoothingLoc = -1;
        GLint m_depthSensitivityLoc = -1;
        GLint m_hasEngineMotionLoc = -1;
        GLint m_hasDepthLoc = -1;

        FrameTarget m_motionTarget;
    };

} // namespace XIME::Graphics::NGFG
