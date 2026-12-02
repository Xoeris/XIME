#include <XIME/Graphics/NGPER/Spatial/ImageEnhancement.hpp>

#include "Sanitize.hpp"

#include <algorithm>

using namespace XIME::Graphics::RHI::GLES;

namespace XIME::Graphics::NGPER::Spatial {

    namespace {

        constexpr char const* kImageEnhancementFrag =
#include "ngper_enhance.frag.inc"
            ;

    } // namespace

    ImageEnhancement::~ImageEnhancement() {
        shutdown();
    }

    bool ImageEnhancement::init(ImageEnhancementConfig const& config) {
        shutdown();
        setConfig(config);

        m_program = Runtime::GPUAcceleration::compileFullscreenProgram(
            kImageEnhancementFrag,
            "NGPER::Spatial::ImageEnhancement"
        );
        if (!m_program) return false;

        m_texelSizeLoc = m_program->getUniformLocationForName("u_texelSize");
        m_sharpnessLoc = m_program->getUniformLocationForName("u_sharpness");
        m_localContrastLoc = m_program->getUniformLocationForName("u_localContrast");
        m_vibrancyLoc = m_program->getUniformLocationForName("u_vibrancy");
        m_exposureLoc = m_program->getUniformLocationForName("u_exposure");
        return true;
    }

    void ImageEnhancement::shutdown() {
        Runtime::GPUAcceleration::destroyRenderTarget(m_target);
        destroyProgram(m_program);
        m_texelSizeLoc = -1;
        m_sharpnessLoc = -1;
        m_localContrastLoc = -1;
        m_vibrancyLoc = -1;
        m_exposureLoc = -1;
    }

    void ImageEnhancement::setConfig(ImageEnhancementConfig const& config) {
        m_config = sanitize(config);
    }

    GLuint ImageEnhancement::process(GLuint sourceTexture, int width, int height) {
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
        m_program->setUniformLocationWith1f(m_sharpnessLoc, m_config.sharpness);
        m_program->setUniformLocationWith1f(m_localContrastLoc, m_config.localContrast);
        m_program->setUniformLocationWith1f(m_vibrancyLoc, m_config.vibrancy);
        m_program->setUniformLocationWith1f(m_exposureLoc, m_config.exposure);

        Runtime::GPUAcceleration::drawFullscreenQuad();
        return m_target.texture;
    }

} // namespace XIME::Graphics::NGPER::Spatial
