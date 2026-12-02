#pragma once

#include <XIME/Export.hpp>
#include <XIME/Graphics/NGPER/Configs.hpp>
#include <XIME/Graphics/NGPER/Runtime/GPUAcceleration.hpp>

namespace XIME::Graphics::NGPER::Procedural {

    /**
     * XIME.Graphics.NGPER.Procedural.GeometryReconstruction
     *
     * Screen-space silhouette & curvature-guided geometric contour reconstruction
     * designed to keep crisp 2D/2.5D shapes (blocks, spikes, icons, UI vectors)
     * sharp and geometrically consistent after upscaling.
     */
    class XIME_DLL GeometryReconstruction {
    public:
        GeometryReconstruction() = default;
        ~GeometryReconstruction();

        GeometryReconstruction(GeometryReconstruction const&) = delete;
        GeometryReconstruction& operator=(GeometryReconstruction const&) = delete;

        bool init(GeometryReconstructionConfig const& config = {});
        void shutdown();
        bool isInitialized() const noexcept { return m_program != nullptr; }

        void setConfig(GeometryReconstructionConfig const& config);
        GeometryReconstructionConfig const& getConfig() const noexcept { return m_config; }

        GLuint process(GLuint sourceTexture, int width, int height);

        Runtime::RenderTarget const& getOutputTarget() const noexcept { return m_target; }

    private:
        GeometryReconstructionConfig m_config;
        XIME::Graphics::RHI::GLES::Program* m_program = nullptr;
        GLint m_texelSizeLoc = -1;
        GLint m_contourStrengthLoc = -1;
        GLint m_curvatureWeightLoc = -1;
        Runtime::RenderTarget m_target;
    };

} // namespace XIME::Graphics::NGPER::Procedural
