#pragma once

#include <XIME/Export.hpp>
#include <XIME/Graphics/NGPER/Configs.hpp>
#include <XIME/Graphics/NGPER/Runtime/GPUAcceleration.hpp>

namespace XIME::Graphics::NGPER::Resolution {

    /**
     * XIME.Graphics.NGPER.Resolution.Reconstruction
     *
     * Sub-pixel resolution reconstruction pass that fuses upscaled color
     * with gradient-guided high-frequency recovery.
     */
    class XIME_DLL Reconstruction {
    public:
        Reconstruction() = default;
        ~Reconstruction();

        Reconstruction(Reconstruction const&) = delete;
        Reconstruction& operator=(Reconstruction const&) = delete;

        bool init(ReconstructionConfig const& config = {});
        void shutdown();
        bool isInitialized() const noexcept { return m_program != nullptr; }

        void setConfig(ReconstructionConfig const& config);
        ReconstructionConfig const& getConfig() const noexcept { return m_config; }

        /// Reconstruct high-resolution output from upscaled texture (and optional reference texture).
        GLuint process(
            GLuint upscaledTexture,
            int width,
            int height,
            GLuint referenceTexture = 0
        );

        Runtime::RenderTarget const& getOutputTarget() const noexcept { return m_target; }

    private:
        ReconstructionConfig m_config;
        XIME::Graphics::RHI::GLES::Program* m_program = nullptr;
        GLint m_texelSizeLoc = -1;
        GLint m_detailRecoveryLoc = -1;
        GLint m_edgePreservationLoc = -1;
        GLint m_hasReferenceLoc = -1;
        Runtime::RenderTarget m_target;
    };

} // namespace XIME::Graphics::NGPER::Resolution
