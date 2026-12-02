#pragma once

#include <XIME/Export.hpp>
#include <XIME/Graphics/NGPER/Configs.hpp>
#include <XIME/Graphics/NGPER/Runtime/GPUAcceleration.hpp>

namespace XIME::Graphics::NGPER::Spatial {

    /**
     * XIME.Graphics.NGPER.Spatial.EdgeReconstruction
     *
     * Directional contour-aware edge reconstruction & anti-aliasing pass
     * that smooths stair-stepping along diagonal edges while keeping text and UI sharp.
     */
    class XIME_DLL EdgeReconstruction {
    public:
        EdgeReconstruction() = default;
        ~EdgeReconstruction();

        EdgeReconstruction(EdgeReconstruction const&) = delete;
        EdgeReconstruction& operator=(EdgeReconstruction const&) = delete;

        bool init(EdgeReconstructionConfig const& config = {});
        void shutdown();
        bool isInitialized() const noexcept { return m_program != nullptr; }

        void setConfig(EdgeReconstructionConfig const& config);
        EdgeReconstructionConfig const& getConfig() const noexcept { return m_config; }

        GLuint process(GLuint sourceTexture, int width, int height);

        Runtime::RenderTarget const& getOutputTarget() const noexcept { return m_target; }

    private:
        EdgeReconstructionConfig m_config;
        XIME::Graphics::RHI::GLES::Program* m_program = nullptr;
        GLint m_texelSizeLoc = -1;
        GLint m_edgeThresholdLoc = -1;
        GLint m_spanMaxLoc = -1;
        GLint m_subpixelBlendLoc = -1;
        Runtime::RenderTarget m_target;
    };

} // namespace XIME::Graphics::NGPER::Spatial
