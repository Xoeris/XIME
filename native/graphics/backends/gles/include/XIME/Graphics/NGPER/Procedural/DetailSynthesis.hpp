#pragma once

#include <XIME/Export.hpp>
#include <XIME/Graphics/NGPER/Configs.hpp>
#include <XIME/Graphics/NGPER/Runtime/GPUAcceleration.hpp>

namespace XIME::Graphics::NGPER::Procedural {

    /**
     * XIME.Graphics.NGPER.Procedural.DetailSynthesis
     *
     * Gradient-modulated procedural high-frequency detail synthesis.
     * Synthesizes fine surface micro-detail in textured regions while suppressing
     * artifacts on flat UI / sky gradients.
     */
    class XIME_DLL DetailSynthesis {
    public:
        DetailSynthesis() = default;
        ~DetailSynthesis();

        DetailSynthesis(DetailSynthesis const&) = delete;
        DetailSynthesis& operator=(DetailSynthesis const&) = delete;

        bool init(DetailSynthesisConfig const& config = {});
        void shutdown();
        bool isInitialized() const noexcept { return m_program != nullptr; }

        void setConfig(DetailSynthesisConfig const& config);
        DetailSynthesisConfig const& getConfig() const noexcept { return m_config; }

        GLuint process(GLuint sourceTexture, int width, int height);

        Runtime::RenderTarget const& getOutputTarget() const noexcept { return m_target; }

    private:
        DetailSynthesisConfig m_config;
        XIME::Graphics::RHI::GLES::Program* m_program = nullptr;
        GLint m_texelSizeLoc = -1;
        GLint m_resolutionLoc = -1;
        GLint m_strengthLoc = -1;
        GLint m_frequencyLoc = -1;
        GLint m_flatSuppressionLoc = -1;
        Runtime::RenderTarget m_target;
    };

} // namespace XIME::Graphics::NGPER::Procedural
