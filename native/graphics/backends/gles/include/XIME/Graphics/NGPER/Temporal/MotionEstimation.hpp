#pragma once

#include <XIME/Export.hpp>
#include <XIME/Graphics/NGPER/Configs.hpp>
#include <XIME/Graphics/NGPER/Runtime/GPUAcceleration.hpp>

namespace XIME::Graphics::NGPER::Temporal {

    /**
     * XIME.Graphics.NGPER.Temporal.MotionEstimation
     *
     * Screen-space gradient optical-flow motion estimator.
     * Encodes normalized 2D motion vectors in RG (0.5 = zero motion)
     * and estimation confidence in B.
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

        /// Estimate motion vectors from previousTexture -> currentTexture.
        GLuint process(
            GLuint currentTexture,
            GLuint previousTexture,
            int width,
            int height
        );

        Runtime::RenderTarget const& getOutputTarget() const noexcept { return m_target; }

    private:
        MotionEstimationConfig m_config;
        XIME::Graphics::RHI::GLES::Program* m_program = nullptr;
        GLint m_texelSizeLoc = -1;
        GLint m_maxDispLoc = -1;
        GLint m_regularizationLoc = -1;
        Runtime::RenderTarget m_target;
    };

} // namespace XIME::Graphics::NGPER::Temporal
