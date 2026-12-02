#include <XIME/Graphics/NGPER/Procedural/TextureReconstruction.hpp>

#include "Sanitize.hpp"

#include <algorithm>

using namespace XIME::Graphics::RHI::GLES;

namespace XIME::Graphics::NGPER::Procedural {

    namespace {

        constexpr char const* kTextureReconstructFrag =
#include "ngper_texture.frag.inc"
            ;

    } // namespace

    TextureReconstruction::~TextureReconstruction() {
        shutdown();
    }

    bool TextureReconstruction::init(TextureReconstructionConfig const& config) {
        shutdown();
        setConfig(config);

        m_program = Runtime::GPUAcceleration::compileFullscreenProgram(
            kTextureReconstructFrag,
            "NGPER::Procedural::TextureReconstruction"
        );
        if (!m_program) return false;

        m_texelSizeLoc = m_program->getUniformLocationForName("u_texelSize");
        m_strengthLoc = m_program->getUniformLocationForName("u_strength");
        m_anisotropyLoc = m_program->getUniformLocationForName("u_anisotropy");
        return true;
    }

    void TextureReconstruction::shutdown() {
        Runtime::GPUAcceleration::destroyRenderTarget(m_target);
        destroyProgram(m_program);
        m_texelSizeLoc = -1;
        m_strengthLoc = -1;
        m_anisotropyLoc = -1;
    }

    void TextureReconstruction::setConfig(TextureReconstructionConfig const& config) {
        m_config = sanitize(config);
    }

    GLuint TextureReconstruction::process(GLuint sourceTexture, int width, int height) {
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
        m_program->setUniformLocationWith1f(m_strengthLoc, m_config.strength);
        m_program->setUniformLocationWith1f(m_anisotropyLoc, m_config.anisotropy);

        Runtime::GPUAcceleration::drawFullscreenQuad();
        return m_target.texture;
    }

} // namespace XIME::Graphics::NGPER::Procedural
