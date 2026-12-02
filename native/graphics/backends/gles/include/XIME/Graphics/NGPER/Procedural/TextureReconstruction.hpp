#pragma once

#include <XIME/Export.hpp>
#include <XIME/Graphics/NGPER/Configs.hpp>
#include <XIME/Graphics/NGPER/Runtime/GPUAcceleration.hpp>

namespace XIME::Graphics::NGPER::Procedural {

    /**
     * XIME.Graphics.NGPER.Procedural.TextureReconstruction
     *
     * Structure-tensor guided anisotropic texture reconstruction pass
     * that restores directional texture patterns lost during downsampling or compression.
     */
    class XIME_DLL TextureReconstruction {
    public:
        TextureReconstruction() = default;
        ~TextureReconstruction();

        TextureReconstruction(TextureReconstruction const&) = delete;
        TextureReconstruction& operator=(TextureReconstruction const&) = delete;

        bool init(TextureReconstructionConfig const& config = {});
        void shutdown();
        bool isInitialized() const noexcept { return m_program != nullptr; }

        void setConfig(TextureReconstructionConfig const& config);
        TextureReconstructionConfig const& getConfig() const noexcept { return m_config; }

        GLuint process(GLuint sourceTexture, int width, int height);

        Runtime::RenderTarget const& getOutputTarget() const noexcept { return m_target; }

    private:
        TextureReconstructionConfig m_config;
        XIME::Graphics::RHI::GLES::Program* m_program = nullptr;
        GLint m_texelSizeLoc = -1;
        GLint m_strengthLoc = -1;
        GLint m_anisotropyLoc = -1;
        Runtime::RenderTarget m_target;
    };

} // namespace XIME::Graphics::NGPER::Procedural
