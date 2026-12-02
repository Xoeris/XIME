#include <XIME/Graphics/NGPER/Temporal/FrameAccumulation.hpp>

#include "Sanitize.hpp"

#include <algorithm>

using namespace XIME::Graphics::RHI::GLES;

namespace XIME::Graphics::NGPER::Temporal {

    namespace {

        constexpr char const* kFrameAccumulationFrag =
#include "ngper_accumulate.frag.inc"
            ;

    } // namespace

    FrameAccumulation::~FrameAccumulation() {
        shutdown();
    }

    bool FrameAccumulation::init(FrameAccumulationConfig const& config) {
        shutdown();
        setConfig(config);

        m_program = Runtime::GPUAcceleration::compileFullscreenProgram(
            kFrameAccumulationFrag,
            "NGPER::Temporal::FrameAccumulation"
        );
        if (!m_program) return false;

        m_texelSizeLoc = m_program->getUniformLocationForName("u_texelSize");
        m_historyWeightLoc = m_program->getUniformLocationForName("u_historyWeight");
        m_varianceGammaLoc = m_program->getUniformLocationForName("u_varianceGamma");
        m_maxDispLoc = m_program->getUniformLocationForName("u_maxDisplacement");
        m_hasHistoryLoc = m_program->getUniformLocationForName("u_hasHistory");
        m_hasMotionLoc = m_program->getUniformLocationForName("u_hasMotion");

        m_program->use();
        GLint histLoc = m_program->getUniformLocationForName("u_historyTexture");
        if (histLoc != -1) {
            m_program->setUniformLocationWith1i(histLoc, 1);
        }
        GLint motLoc = m_program->getUniformLocationForName("u_motionTexture");
        if (motLoc != -1) {
            m_program->setUniformLocationWith1i(motLoc, 2);
        }

        m_hasHistory = false;
        m_writeIndex = 0;
        return true;
    }

    void FrameAccumulation::shutdown() {
        Runtime::GPUAcceleration::destroyRenderTarget(m_history[0]);
        Runtime::GPUAcceleration::destroyRenderTarget(m_history[1]);
        destroyProgram(m_program);
        m_hasHistory = false;
        m_writeIndex = 0;
    }

    void FrameAccumulation::resetHistory() {
        m_hasHistory = false;
    }

    void FrameAccumulation::setConfig(FrameAccumulationConfig const& config) {
        m_config = sanitize(config);
    }

    GLuint FrameAccumulation::process(
        GLuint currentTexture,
        GLuint motionTexture,
        int width,
        int height
    ) {
        if (!m_program || currentTexture == 0 || width <= 0 || height <= 0) {
            return 0;
        }

        Runtime::GLStateScope guard;

        bool sizeChanged = (m_history[0].width != width || m_history[0].height != height);
        if (!Runtime::GPUAcceleration::ensureRenderTarget(m_history[0], width, height, true)
            || !Runtime::GPUAcceleration::ensureRenderTarget(m_history[1], width, height, true)) {
            return 0;
        }
        if (sizeChanged) {
            m_hasHistory = false;
        }

        int readIndex = 1 - m_writeIndex;
        auto const& dst = m_history[m_writeIndex];
        auto const& prev = m_history[readIndex];

        glDisable(GL_BLEND);
        glDisable(GL_SCISSOR_TEST);
        Runtime::GPUAcceleration::bindRenderTarget(dst);

        m_program->use();
        Runtime::GPUAcceleration::bindTextureUnit(currentTexture, 0);
        if (m_hasHistory) {
            Runtime::GPUAcceleration::bindTextureUnit(prev.texture, 1);
        }
        if (motionTexture != 0) {
            Runtime::GPUAcceleration::bindTextureUnit(motionTexture, 2);
        }

        m_program->setUniformLocationWith2f(
            m_texelSizeLoc,
            1.0f / static_cast<float>(width),
            1.0f / static_cast<float>(height)
        );
        m_program->setUniformLocationWith1f(m_historyWeightLoc, m_config.historyWeight);
        m_program->setUniformLocationWith1f(m_varianceGammaLoc, m_config.varianceGamma);
        m_program->setUniformLocationWith1f(m_maxDispLoc, m_config.maxDisplacement);
        m_program->setUniformLocationWith1f(m_hasHistoryLoc, m_hasHistory ? 1.0f : 0.0f);
        m_program->setUniformLocationWith1f(m_hasMotionLoc, motionTexture != 0 ? 1.0f : 0.0f);

        Runtime::GPUAcceleration::drawFullscreenQuad();

        m_hasHistory = true;
        m_writeIndex = readIndex;
        return dst.texture;
    }

    GLuint FrameAccumulation::getPreviousFrameTexture() const noexcept {
        if (!m_hasHistory) return 0;
        return m_history[1 - m_writeIndex].texture;
    }

    Runtime::RenderTarget const& FrameAccumulation::getOutputTarget() const noexcept {
        return m_history[1 - m_writeIndex];
    }

} // namespace XIME::Graphics::NGPER::Temporal
