#include <XIME/Graphics/NGPER/Spatial/EdgeReconstruction.hpp>

#include "Sanitize.hpp"

#include <algorithm>

using namespace XIME::Graphics::RHI::GLES;

namespace XIME::Graphics::NGPER::Spatial {

    namespace {

        constexpr char const* kEdgeReconstructFrag =
#include "ngper_edge.frag.inc"
            ;

    } // namespace

    EdgeReconstruction::~EdgeReconstruction() {
        shutdown();
    }

    bool EdgeReconstruction::init(EdgeReconstructionConfig const& config) {
        shutdown();
        setConfig(config);

        m_program = Runtime::GPUAcceleration::compileFullscreenProgram(
            kEdgeReconstructFrag,
            "NGPER::Spatial::EdgeReconstruction"
        );
        if (!m_program) return false;

        m_texelSizeLoc = m_program->getUniformLocationForName("u_texelSize");
        m_edgeThresholdLoc = m_program->getUniformLocationForName("u_edgeThreshold");
        m_spanMaxLoc = m_program->getUniformLocationForName("u_spanMax");
        m_subpixelBlendLoc = m_program->getUniformLocationForName("u_subpixelBlend");
        return true;
    }

    void EdgeReconstruction::shutdown() {
        Runtime::GPUAcceleration::destroyRenderTarget(m_target);
        destroyProgram(m_program);
        m_texelSizeLoc = -1;
        m_edgeThresholdLoc = -1;
        m_spanMaxLoc = -1;
        m_subpixelBlendLoc = -1;
    }

    void EdgeReconstruction::setConfig(EdgeReconstructionConfig const& config) {
        m_config = sanitize(config);
    }

    GLuint EdgeReconstruction::process(GLuint sourceTexture, int width, int height) {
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
        m_program->setUniformLocationWith1f(m_edgeThresholdLoc, m_config.edgeThreshold);
        m_program->setUniformLocationWith1f(m_spanMaxLoc, m_config.spanMax);
        m_program->setUniformLocationWith1f(m_subpixelBlendLoc, m_config.subpixelBlend);

        Runtime::GPUAcceleration::drawFullscreenQuad();
        return m_target.texture;
    }

} // namespace XIME::Graphics::NGPER::Spatial
