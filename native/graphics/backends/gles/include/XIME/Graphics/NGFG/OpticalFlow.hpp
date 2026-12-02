#pragma once

#include <XIME/Graphics/GL.hpp>
#include <XIME/Export.hpp>
#include <XIME/Graphics/NGFG/Configs.hpp>

namespace XIME::Graphics::NGFG {

    /**
     * Self-contained OpenGL render target for NGFG passes.
     */
    struct XIME_DLL FrameTarget {
        GLuint fbo = 0;
        GLuint texture = 0;
        int width = 0;
        int height = 0;

        bool isValid() const noexcept {
            return fbo != 0 && texture != 0 && width > 0 && height > 0;
        }
    };

    /**
     * XIME.Graphics.NGFG.OpticalFlow
     *
     * Bidirectional screen-space optical flow estimator.
     * Computes forward flow (prev -> curr) and backward flow (curr -> prev),
     * plus a forward-backward consistency confidence/occlusion mask in channel B.
     */
    class XIME_DLL OpticalFlow {
    public:
        OpticalFlow() = default;
        ~OpticalFlow();

        OpticalFlow(OpticalFlow const&) = delete;
        OpticalFlow& operator=(OpticalFlow const&) = delete;

        bool init(OpticalFlowConfig const& config = {});
        void shutdown();
        bool isInitialized() const noexcept { return m_flowProgram != nullptr; }

        void setConfig(OpticalFlowConfig const& config);
        OpticalFlowConfig const& getConfig() const noexcept { return m_config; }

        /**
         * Compute bidirectional optical flow between prevTexture and currTexture.
         *
         * @return Forward flow texture handle (RG = encoded velocity, B = confidence), or 0 on failure.
         */
        GLuint compute(
            GLuint prevTexture,
            GLuint currTexture,
            int width,
            int height,
            GLuint depthTexture = 0
        );

        FrameTarget const& getForwardFlowTarget() const noexcept { return m_forwardTarget; }
        FrameTarget const& getBackwardFlowTarget() const noexcept { return m_backwardTarget; }

    private:
        OpticalFlowConfig m_config;
        XIME::Graphics::RHI::GLES::Program* m_flowProgram = nullptr;
        GLint m_texelSizeLoc = -1;
        GLint m_maxDispLoc = -1;
        GLint m_regularizationLoc = -1;
        GLint m_hasDepthLoc = -1;

        FrameTarget m_forwardTarget;
        FrameTarget m_backwardTarget;
    };

} // namespace XIME::Graphics::NGFG
