#include <XIME/Graphics/NGPER/Resolution/Downsampling.hpp>

#include "Sanitize.hpp"

#include <algorithm>
#include <cmath>

using namespace XIME::Graphics::RHI::GLES;

namespace XIME::Graphics::NGPER::Resolution {

    namespace {

        constexpr char const* kDownsampleFrag =
#include "ngper_downsample.frag.inc"
            ;

    } // namespace

    Downsampling::~Downsampling() {
        shutdown();
    }

    bool Downsampling::init(DownsamplingConfig const& config) {
        shutdown();
        setConfig(config);

        m_program = Runtime::GPUAcceleration::compileFullscreenProgram(
            kDownsampleFrag,
            "NGPER::Resolution::Downsampling"
        );
        if (!m_program) return false;

        m_texelSizeLoc = m_program->getUniformLocationForName("u_texelSize");
        m_karisLoc = m_program->getUniformLocationForName("u_karis");
        return true;
    }

    void Downsampling::shutdown() {
        Runtime::GPUAcceleration::destroyRenderTarget(m_target);
        destroyProgram(m_program);
        m_texelSizeLoc = -1;
        m_karisLoc = -1;
    }

    void Downsampling::setConfig(DownsamplingConfig const& config) {
        m_config = sanitize(config);
    }

    GLuint Downsampling::process(GLuint sourceTexture, int sourceWidth, int sourceHeight) {
        int dstW = std::max(2, static_cast<int>(std::round(sourceWidth * m_config.scale)));
        int dstH = std::max(2, static_cast<int>(std::round(sourceHeight * m_config.scale)));
        return processToSize(sourceTexture, sourceWidth, sourceHeight, dstW, dstH);
    }

    GLuint Downsampling::processToSize(
        GLuint sourceTexture,
        int sourceWidth,
        int sourceHeight,
        int dstWidth,
        int dstHeight
    ) {
        if (!m_program || sourceTexture == 0 || sourceWidth <= 0 || sourceHeight <= 0 || dstWidth <= 0 || dstHeight <= 0) {
            return 0;
        }

        Runtime::GLStateScope guard;
        if (!Runtime::GPUAcceleration::ensureRenderTarget(m_target, dstWidth, dstHeight, true)) {
            return 0;
        }

        glDisable(GL_BLEND);
        glDisable(GL_SCISSOR_TEST);
        Runtime::GPUAcceleration::bindRenderTarget(m_target);

        m_program->use();
        Runtime::GPUAcceleration::bindTextureUnit(sourceTexture, 0);
        m_program->setUniformLocationWith2f(
            m_texelSizeLoc,
            1.0f / static_cast<float>(sourceWidth),
            1.0f / static_cast<float>(sourceHeight)
        );
        m_program->setUniformLocationWith1f(m_karisLoc, m_config.karisAverage ? 1.0f : 0.0f);

        Runtime::GPUAcceleration::drawFullscreenQuad();
        return m_target.texture;
    }

} // namespace XIME::Graphics::NGPER::Resolution
