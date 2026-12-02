#include <XIME/Graphics/NGPER/Procedural/GeometryReconstruction.hpp>

#include "Sanitize.hpp"

#include <algorithm>

using namespace XIME::Graphics::RHI::GLES;

namespace XIME::Graphics::NGPER::Procedural {

    namespace {

        constexpr char const* kGeometryReconstructFrag =
#include "ngper_geometry.frag.inc"
            ;

    } // namespace

    GeometryReconstruction::~GeometryReconstruction() {
        shutdown();
    }

    bool GeometryReconstruction::init(GeometryReconstructionConfig const& config) {
        shutdown();
        setConfig(config);

        m_program = Runtime::GPUAcceleration::compileFullscreenProgram(
            kGeometryReconstructFrag,
            "NGPER::Procedural::GeometryReconstruction"
        );
        if (!m_program) return false;

        m_texelSizeLoc = m_program->getUniformLocationForName("u_texelSize");
        m_contourStrengthLoc = m_program->getUniformLocationForName("u_contourStrength");
        m_curvatureWeightLoc = m_program->getUniformLocationForName("u_curvatureWeight");
        return true;
    }

    void GeometryReconstruction::shutdown() {
        Runtime::GPUAcceleration::destroyRenderTarget(m_target);
        destroyProgram(m_program);
        m_texelSizeLoc = -1;
        m_contourStrengthLoc = -1;
        m_curvatureWeightLoc = -1;
    }

    void GeometryReconstruction::setConfig(GeometryReconstructionConfig const& config) {
        m_config = sanitize(config);
    }

    GLuint GeometryReconstruction::process(GLuint sourceTexture, int width, int height) {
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
        m_program->setUniformLocationWith1f(m_contourStrengthLoc, m_config.contourStrength);
        m_program->setUniformLocationWith1f(m_curvatureWeightLoc, m_config.curvatureWeight);

        Runtime::GPUAcceleration::drawFullscreenQuad();
        return m_target.texture;
    }

} // namespace XIME::Graphics::NGPER::Procedural
