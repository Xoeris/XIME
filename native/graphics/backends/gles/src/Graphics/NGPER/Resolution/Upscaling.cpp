#include <XIME/Graphics/NGPER/Resolution/Upscaling.hpp>

#include "Sanitize.hpp"

#include <algorithm>

using namespace XIME::Graphics::RHI::GLES;

namespace XIME::Graphics::NGPER::Resolution {

    namespace {

        constexpr char const* kUpscaleFrag =
#include "ngper_upscale.frag.inc"
            ;

    } // namespace

    Upscaling::~Upscaling() {
        shutdown();
    }

    bool Upscaling::init(UpscalingConfig const& config) {
        shutdown();
        setConfig(config);

        m_program = Runtime::GPUAcceleration::compileFullscreenProgram(
            kUpscaleFrag,
            "NGPER::Resolution::Upscaling"
        );
        if (!m_program) return false;

        m_srcTexelSizeLoc = m_program->getUniformLocationForName("u_srcTexelSize");
        m_srcSizeLoc = m_program->getUniformLocationForName("u_srcSize");
        m_edgeStrengthLoc = m_program->getUniformLocationForName("u_edgeStrength");
        m_antiRingingLoc = m_program->getUniformLocationForName("u_antiRinging");
        return true;
    }

    void Upscaling::shutdown() {
        Runtime::GPUAcceleration::destroyRenderTarget(m_target);
        destroyProgram(m_program);
        m_srcTexelSizeLoc = -1;
        m_srcSizeLoc = -1;
        m_edgeStrengthLoc = -1;
        m_antiRingingLoc = -1;
    }

    void Upscaling::setConfig(UpscalingConfig const& config) {
        m_config = sanitize(config);
    }

    GLuint Upscaling::process(
        GLuint sourceTexture,
        int sourceWidth,
        int sourceHeight,
        int targetWidth,
        int targetHeight
    ) {
        if (!m_program || sourceTexture == 0 || sourceWidth <= 0 || sourceHeight <= 0 || targetWidth <= 0 || targetHeight <= 0) {
            return 0;
        }

        Runtime::GLStateScope guard;
        if (!Runtime::GPUAcceleration::ensureRenderTarget(m_target, targetWidth, targetHeight, true)) {
            return 0;
        }

        glDisable(GL_BLEND);
        glDisable(GL_SCISSOR_TEST);
        Runtime::GPUAcceleration::bindRenderTarget(m_target);

        m_program->use();
        Runtime::GPUAcceleration::bindTextureUnit(sourceTexture, 0);
        m_program->setUniformLocationWith2f(
            m_srcTexelSizeLoc,
            1.0f / static_cast<float>(sourceWidth),
            1.0f / static_cast<float>(sourceHeight)
        );
        m_program->setUniformLocationWith2f(
            m_srcSizeLoc,
            static_cast<float>(sourceWidth),
            static_cast<float>(sourceHeight)
        );
        m_program->setUniformLocationWith1f(m_edgeStrengthLoc, m_config.edgeAdaptiveStrength);
        m_program->setUniformLocationWith1f(m_antiRingingLoc, m_config.antiRinging);

        Runtime::GPUAcceleration::drawFullscreenQuad();
        return m_target.texture;
    }

} // namespace XIME::Graphics::NGPER::Resolution
