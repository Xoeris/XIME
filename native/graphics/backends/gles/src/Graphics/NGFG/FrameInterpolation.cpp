#include <XIME/Graphics/NGFG/FrameInterpolation.hpp>

#include "Sanitize.hpp"

#include <algorithm>

using namespace XIME::Graphics::RHI::GLES;

namespace XIME::Graphics::NGFG {

    namespace {

        constexpr char const* kInterpVertShader = R"(
attribute vec4 a_position;
attribute vec2 a_texCoord;

#ifdef GL_ES
varying mediump vec2 v_texCoord;
#else
varying vec2 v_texCoord;
#endif

void main() {
    gl_Position = a_position;
    v_texCoord = a_texCoord;
}
)";

        constexpr char const* kInterpFragShader =
#include "ngfg_interpolate.frag.inc"
            ;

        struct InterpGLGuard {
            GLint fbo = 0;
            GLint vp[4] = {0, 0, 0, 0};
            GLint prog = 0;
            GLint activeTex = GL_TEXTURE0;
            GLint tex2D = 0;
            GLint arrayBuf = 0;
            GLboolean blend = GL_FALSE;
            GLboolean scissor = GL_FALSE;

            InterpGLGuard() {
                glGetIntegerv(GL_FRAMEBUFFER_BINDING, &fbo);
                glGetIntegerv(GL_VIEWPORT, vp);
                glGetIntegerv(GL_CURRENT_PROGRAM, &prog);
                glGetIntegerv(GL_ACTIVE_TEXTURE, &activeTex);
                glGetIntegerv(GL_TEXTURE_BINDING_2D, &tex2D);
                glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &arrayBuf);
                blend = glIsEnabled(GL_BLEND);
                scissor = glIsEnabled(GL_SCISSOR_TEST);
            }

            ~InterpGLGuard() {
                glBindFramebuffer(GL_FRAMEBUFFER, static_cast<GLuint>(fbo));
                glViewport(vp[0], vp[1], vp[2], vp[3]);
                glBindBuffer(GL_ARRAY_BUFFER, static_cast<GLuint>(arrayBuf));
                glActiveTexture(static_cast<GLenum>(activeTex));
                glBindTexture(GL_TEXTURE_2D, static_cast<GLuint>(tex2D));
                if (blend) glEnable(GL_BLEND); else glDisable(GL_BLEND);
                if (scissor) glEnable(GL_SCISSOR_TEST); else glDisable(GL_SCISSOR_TEST);
                useProgram(static_cast<GLuint>(prog));
            }
        };

        bool ensureOutputTarget(FrameTarget& target, int width, int height) {
            if (width <= 0 || height <= 0) return false;
            if (target.isValid() && target.width == width && target.height == height) return true;

            if (target.fbo != 0) glDeleteFramebuffers(1, &target.fbo);
            if (target.texture != 0) glDeleteTextures(1, &target.texture);
            target = {};

            glGenTextures(1, &target.texture);
            glBindTexture(GL_TEXTURE_2D, target.texture);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);

            glGenFramebuffers(1, &target.fbo);
            glBindFramebuffer(GL_FRAMEBUFFER, target.fbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, target.texture, 0);

            if (glCheckFramebufferStatus(GL_FRAMEBUFFER) != GL_FRAMEBUFFER_COMPLETE) {
                glDeleteFramebuffers(1, &target.fbo);
                glDeleteTextures(1, &target.texture);
                target = {};
                return false;
            }
            target.width = width;
            target.height = height;
            return true;
        }

    } // namespace

    FrameInterpolation::~FrameInterpolation() {
        shutdown();
    }

    bool FrameInterpolation::init(FrameInterpolationConfig const& config) {
        shutdown();
        setConfig(config);

        m_program = new Program();
        if (!m_program->initWithVertexShaderByteArray(kInterpVertShader, kInterpFragShader)) {
            logError(
                "[XIME.Graphics.NGFG::FrameInterpolation] Failed to compile shader: {}",
                m_program->fragmentShaderLog() ? m_program->fragmentShaderLog() : "(none)"
            );
            delete m_program;
            m_program = nullptr;
            return false;
        }

        m_program->addAttribute(kAttributePosition, kVertexPosition);
        m_program->addAttribute(kAttributeTexCoord, kVertexTexCoord);
        if (!m_program->link()) {
            logError("[XIME.Graphics.NGFG::FrameInterpolation] Failed to link shader");
            delete m_program;
            m_program = nullptr;
            return false;
        }

        m_program->use();
        m_program->setUniformLocationWith1i(m_program->getUniformLocationForName("u_prevTexture"), 0);
        m_program->setUniformLocationWith1i(m_program->getUniformLocationForName("u_currTexture"), 1);
        m_program->setUniformLocationWith1i(m_program->getUniformLocationForName("u_motionTexture"), 2);
        m_program->setUniformLocationWith1i(m_program->getUniformLocationForName("u_depthTexture"), 3);

        m_texelSizeLoc = m_program->getUniformLocationForName("u_texelSize");
        m_maxDispLoc = m_program->getUniformLocationForName("u_maxDisplacement");
        m_phaseLoc = m_program->getUniformLocationForName("u_phase");
        m_occlusionSensLoc = m_program->getUniformLocationForName("u_occlusionSensitivity");
        m_ghostingSuppLoc = m_program->getUniformLocationForName("u_ghostingSuppression");
        m_hasMotionLoc = m_program->getUniformLocationForName("u_hasMotion");
        m_hasDepthLoc = m_program->getUniformLocationForName("u_hasDepth");
        return true;
    }

    void FrameInterpolation::shutdown() {
        if (m_outputTarget.fbo != 0) glDeleteFramebuffers(1, &m_outputTarget.fbo);
        if (m_outputTarget.texture != 0) glDeleteTextures(1, &m_outputTarget.texture);
        m_outputTarget = {};
        destroyProgram(m_program);
    }

    void FrameInterpolation::setConfig(FrameInterpolationConfig const& config) {
        m_config = sanitize(config);
    }

    GLuint FrameInterpolation::interpolate(
        GLuint prevTexture,
        GLuint currTexture,
        GLuint motionTexture,
        int width,
        int height,
        float t,
        GLuint depthTexture
    ) {
        if (!m_program || prevTexture == 0 || currTexture == 0 || width <= 0 || height <= 0) {
            return 0;
        }

        InterpGLGuard guard;
        if (!ensureOutputTarget(m_outputTarget, width, height)) {
            return 0;
        }

        glDisable(GL_BLEND);
        glDisable(GL_SCISSOR_TEST);
        glBindFramebuffer(GL_FRAMEBUFFER, m_outputTarget.fbo);
        glViewport(0, 0, width, height);

        m_program->use();
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, prevTexture);
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, currTexture);
        if (motionTexture != 0) {
            glActiveTexture(GL_TEXTURE2);
            glBindTexture(GL_TEXTURE_2D, motionTexture);
        }
        if (depthTexture != 0) {
            glActiveTexture(GL_TEXTURE3);
            glBindTexture(GL_TEXTURE_2D, depthTexture);
        }

        m_program->setUniformLocationWith2f(
            m_texelSizeLoc,
            1.0f / static_cast<float>(width),
            1.0f / static_cast<float>(height)
        );
        m_program->setUniformLocationWith1f(m_maxDispLoc, m_config.maxDisplacement);
        m_program->setUniformLocationWith1f(m_phaseLoc, std::clamp(t, 0.0f, 1.0f));
        m_program->setUniformLocationWith1f(m_occlusionSensLoc, m_config.occlusionSensitivity);
        m_program->setUniformLocationWith1f(m_ghostingSuppLoc, m_config.ghostingSuppression);
        m_program->setUniformLocationWith1f(m_hasMotionLoc, motionTexture != 0 ? 1.0f : 0.0f);
        m_program->setUniformLocationWith1f(m_hasDepthLoc, depthTexture != 0 ? 1.0f : 0.0f);

        static constexpr GLfloat kVerts[] = {
            -1.0f, -1.0f,  1.0f, -1.0f,
            -1.0f,  1.0f,  1.0f,  1.0f,
        };
        static constexpr GLfloat kUVs[] = {
            0.0f, 0.0f,  1.0f, 0.0f,
            0.0f, 1.0f,  1.0f, 1.0f,
        };
        glBindBuffer(GL_ARRAY_BUFFER, 0);
        enableVertexAttribs(kVertexFlagPosition | kVertexFlagTexCoord);
        glVertexAttribPointer(kVertexPosition, 2, GL_FLOAT, GL_FALSE, 0, kVerts);
        glVertexAttribPointer(kVertexTexCoord, 2, GL_FLOAT, GL_FALSE, 0, kUVs);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);

        return m_outputTarget.texture;
    }

} // namespace XIME::Graphics::NGFG
