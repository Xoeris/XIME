#include <XIME/Graphics/NGPER/Procedural/DetailSynthesis.hpp>

#include "Sanitize.hpp"

#include <algorithm>

using namespace XIME::Graphics::RHI::GLES;

namespace XIME::Graphics::NGPER::Procedural {

    namespace {

        constexpr char const* kDetailSynthesisFrag =
#include "ngper_detail.frag.inc"
            ;

    } // namespace

    DetailSynthesis::~DetailSynthesis() {
        shutdown();
    }

    bool DetailSynthesis::init(DetailSynthesisConfig const& config) {
        shutdown();
        setConfig(config);

        m_program = Runtime::GPUAcceleration::compileFullscreenProgram(
            kDetailSynthesisFrag,
            "NGPER::Procedural::DetailSynthesis"
        );
        if (!m_program) return false;

        m_texelSizeLoc = m_program->getUniformLocationForName("u_texelSize");
        m_resolutionLoc = m_program->getUniformLocationForName("u_resolution");
        m_strengthLoc = m_program->getUniformLocationForName("u_strength");
        m_frequencyLoc = m_program->getUniformLocationForName("u_frequency");
        m_flatSuppressionLoc = m_program->getUniformLocationForName("u_flatSuppression");
        return true;
    }

    void DetailSynthesis::shutdown() {
        Runtime::GPUAcceleration::destroyRenderTarget(m_target);
        destroyProgram(m_program);
        m_texelSizeLoc = -1;
        m_resolutionLoc = -1;
        m_strengthLoc = -1;
        m_frequencyLoc = -1;
        m_flatSuppressionLoc = -1;
    }

    void DetailSynthesis::setConfig(DetailSynthesisConfig const& config) {
        m_config = sanitize(config);
    }

    GLuint DetailSynthesis::process(GLuint sourceTexture, int width, int height) {
        if (!m_program || sourceTexture == 0 || width <= 0 || height <= 0) {
            return 0;
        }

        Runtime::GLStateScope guard;
        if (!Runtime::GPUAcceleration::ensureRenderTarget(m_target, width, height, true)) {
            return 0;
        }

        glDisable(GL_BLEND);
        glDisable(GL_SCISSOR_TEST);
        Runtime::GPUAcceleration::bindRenderTarget(m_target);

        m_program->use();
        Runtime::GPUAcceleration::bindTextureUnit(sourceTexture, 0);
        m_program->setUniformLocationWith2f(
            m_texelSizeLoc,
            1.0f / static_cast<float>(width),
            1.0f / static_cast<float>(height)
        );
        m_program->setUniformLocationWith2f(
            m_resolutionLoc,
            static_cast<float>(width),
            static_cast<float>(height)
        );
        m_program->setUniformLocationWith1f(m_strengthLoc, m_config.strength);
        m_program->setUniformLocationWith1f(m_frequencyLoc, m_config.frequency);
        m_program->setUniformLocationWith1f(m_flatSuppressionLoc, m_config.flatSuppression);

        Runtime::GPUAcceleration::drawFullscreenQuad();
        return m_target.texture;
    }

} // namespace XIME::Graphics::NGPER::Procedural
