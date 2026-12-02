#include <XIME/Graphics/NGPER/Resolution/Reconstruction.hpp>

#include "Sanitize.hpp"

#include <algorithm>

using namespace XIME::Graphics::RHI::GLES;

namespace XIME::Graphics::NGPER::Resolution {

    namespace {

        constexpr char const* kReconstructionFrag =
#include "ngper_reconstruct.frag.inc"
            ;

    } // namespace

    Reconstruction::~Reconstruction() {
        shutdown();
    }

    bool Reconstruction::init(ReconstructionConfig const& config) {
        shutdown();
        setConfig(config);

        m_program = Runtime::GPUAcceleration::compileFullscreenProgram(
            kReconstructionFrag,
            "NGPER::Resolution::Reconstruction"
        );
        if (!m_program) return false;

        m_texelSizeLoc = m_program->getUniformLocationForName("u_texelSize");
        m_detailRecoveryLoc = m_program->getUniformLocationForName("u_detailRecovery");
        m_edgePreservationLoc = m_program->getUniformLocationForName("u_edgePreservation");
        m_hasReferenceLoc = m_program->getUniformLocationForName("u_hasReference");

        m_program->use();
        GLint refLoc = m_program->getUniformLocationForName("u_referenceTexture");
        if (refLoc != -1) {
            m_program->setUniformLocationWith1i(refLoc, 1);
        }
        return true;
    }

    void Reconstruction::shutdown() {
        Runtime::GPUAcceleration::destroyRenderTarget(m_target);
        destroyProgram(m_program);
        m_texelSizeLoc = -1;
        m_detailRecoveryLoc = -1;
        m_edgePreservationLoc = -1;
        m_hasReferenceLoc = -1;
    }

    void Reconstruction::setConfig(ReconstructionConfig const& config) {
        m_config = sanitize(config);
    }

    GLuint Reconstruction::process(
        GLuint upscaledTexture,
        int width,
        int height,
        GLuint referenceTexture
    ) {
        if (!m_program || upscaledTexture == 0 || width <= 0 || height <= 0) {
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
        Runtime::GPUAcceleration::bindTextureUnit(upscaledTexture, 0);
        if (referenceTexture != 0) {
            Runtime::GPUAcceleration::bindTextureUnit(referenceTexture, 1);
        }

        m_program->setUniformLocationWith2f(
            m_texelSizeLoc,
            1.0f / static_cast<float>(width),
            1.0f / static_cast<float>(height)
        );
        m_program->setUniformLocationWith1f(m_detailRecoveryLoc, m_config.detailRecovery);
        m_program->setUniformLocationWith1f(m_edgePreservationLoc, m_config.edgePreservation);
        m_program->setUniformLocationWith1f(m_hasReferenceLoc, referenceTexture != 0 ? 1.0f : 0.0f);

        Runtime::GPUAcceleration::drawFullscreenQuad();
        return m_target.texture;
    }

} // namespace XIME::Graphics::NGPER::Resolution
