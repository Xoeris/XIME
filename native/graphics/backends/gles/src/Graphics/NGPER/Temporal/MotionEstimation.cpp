#include <XIME/Graphics/NGPER/Temporal/MotionEstimation.hpp>

#include "Sanitize.hpp"

#include <algorithm>
#include <cmath>

using namespace XIME::Graphics::RHI::GLES;

namespace XIME::Graphics::NGPER::Temporal {

    namespace {

        constexpr char const* kMotionEstimationFrag =
#include "ngper_motion.frag.inc"
            ;

    } // namespace

    MotionEstimation::~MotionEstimation() {
        shutdown();
    }

    bool MotionEstimation::init(MotionEstimationConfig const& config) {
        shutdown();
        setConfig(config);

        m_program = Runtime::GPUAcceleration::compileFullscreenProgram(
            kMotionEstimationFrag,
            "NGPER::Temporal::MotionEstimation"
        );
        if (!m_program) return false;

        m_texelSizeLoc = m_program->getUniformLocationForName("u_texelSize");
        m_maxDispLoc = m_program->getUniformLocationForName("u_maxDisplacement");
        m_regularizationLoc = m_program->getUniformLocationForName("u_regularization");

        m_program->use();
        GLint prevLoc = m_program->getUniformLocationForName("u_prevTexture");
        if (prevLoc != -1) {
            m_program->setUniformLocationWith1i(prevLoc, 1);
        }
        return true;
    }

    void MotionEstimation::shutdown() {
        Runtime::GPUAcceleration::destroyRenderTarget(m_target);
        destroyProgram(m_program);
        m_texelSizeLoc = -1;
        m_maxDispLoc = -1;
        m_regularizationLoc = -1;
    }

    void MotionEstimation::setConfig(MotionEstimationConfig const& config) {
        m_config = sanitize(config);
    }

    GLuint MotionEstimation::process(
        GLuint currentTexture,
        GLuint previousTexture,
        int width,
        int height
    ) {
        if (!m_program || currentTexture == 0 || previousTexture == 0 || width <= 0 || height <= 0) {
            return 0;
        }

        int outW = std::max(2, static_cast<int>(std::round(width * m_config.fieldScale)));
        int outH = std::max(2, static_cast<int>(std::round(height * m_config.fieldScale)));

        Runtime::GLStateScope guard;
        if (!Runtime::GPUAcceleration::ensureRenderTarget(m_target, outW, outH, true)) {
            return 0;
        }

        glDisable(GL_BLEND);
        glDisable(GL_SCISSOR_TEST);
        Runtime::GPUAcceleration::bindRenderTarget(m_target);

        m_program->use();
        Runtime::GPUAcceleration::bindTextureUnit(currentTexture, 0);
        Runtime::GPUAcceleration::bindTextureUnit(previousTexture, 1);

        m_program->setUniformLocationWith2f(
            m_texelSizeLoc,
            1.0f / static_cast<float>(width),
            1.0f / static_cast<float>(height)
        );
        m_program->setUniformLocationWith1f(m_maxDispLoc, m_config.maxDisplacement);
        m_program->setUniformLocationWith1f(m_regularizationLoc, m_config.regularization);

        Runtime::GPUAcceleration::drawFullscreenQuad();
        return m_target.texture;
    }

} // namespace XIME::Graphics::NGPER::Temporal
