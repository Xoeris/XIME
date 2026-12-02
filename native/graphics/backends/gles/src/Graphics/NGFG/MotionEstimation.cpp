#include <XIME/Graphics/NGFG/MotionEstimation.hpp>

#include "Sanitize.hpp"

#include <algorithm>

using namespace XIME::Graphics::RHI::GLES;

namespace XIME::Graphics::NGFG {

    namespace {

        constexpr char const* kMotionVertShader = R"(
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

        constexpr char const* kMotionRefineFrag =
#include "ngfg_motion.frag.inc"
            ;

        struct MotionGLGuard {
            GLint fbo = 0;
            GLint vp[4] = {0, 0, 0, 0};
            GLint prog = 0;
            GLint activeTex = GL_TEXTURE0;
            GLint tex2D = 0;
            GLint arrayBuf = 0;
            GLboolean blend = GL_FALSE;
            GLboolean scissor = GL_FALSE;

            MotionGLGuard() {
                glGetIntegerv(GL_FRAMEBUFFER_BINDING, &fbo);
                glGetIntegerv(GL_VIEWPORT, vp);
                glGetIntegerv(GL_CURRENT_PROGRAM, &prog);
                glGetIntegerv(GL_ACTIVE_TEXTURE, &activeTex);
                glGetIntegerv(GL_TEXTURE_BINDING_2D, &tex2D);
                glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &arrayBuf);
                blend = glIsEnabled(GL_BLEND);
                scissor = glIsEnabled(GL_SCISSOR_TEST);
            }

            ~MotionGLGuard() {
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

        bool ensureMotionTarget(FrameTarget& target, int width, int height) {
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

    MotionEstimation::~MotionEstimation() {
        shutdown();
    }

    bool MotionEstimation::init(MotionEstimationConfig const& config) {
        shutdown();
        setConfig(config);

        m_program = new Program();
        if (!m_program->initWithVertexShaderByteArray(kMotionVertShader, kMotionRefineFrag)) {
            logError(
                "[XIME.Graphics.NGFG::MotionEstimation] Failed to compile shader: {}",
                m_program->fragmentShaderLog() ? m_program->fragmentShaderLog() : "(none)"
            );
            delete m_program;
            m_program = nullptr;
            return false;
        }

        m_program->addAttribute(kAttributePosition, kVertexPosition);
        m_program->addAttribute(kAttributeTexCoord, kVertexTexCoord);
        if (!m_program->link()) {
            logError("[XIME.Graphics.NGFG::MotionEstimation] Failed to link shader");
            delete m_program;
            m_program = nullptr;
            return false;
        }

        m_program->use();
        m_program->setUniformLocationWith1i(m_program->getUniformLocationForName("u_fwdFlow"), 0);
        m_program->setUniformLocationWith1i(m_program->getUniformLocationForName("u_bwdFlow"), 1);
        m_program->setUniformLocationWith1i(m_program->getUniformLocationForName("u_engineMotion"), 2);
        m_program->setUniformLocationWith1i(m_program->getUniformLocationForName("u_depthTexture"), 3);

        m_texelSizeLoc = m_program->getUniformLocationForName("u_texelSize");
        m_engineTrustLoc = m_program->getUniformLocationForName("u_engineTrust");
        m_spatialSmoothingLoc = m_program->getUniformLocationForName("u_spatialSmoothing");
        m_depthSensitivityLoc = m_program->getUniformLocationForName("u_depthSensitivity");
        m_hasEngineMotionLoc = m_program->getUniformLocationForName("u_hasEngineMotion");
        m_hasDepthLoc = m_program->getUniformLocationForName("u_hasDepth");
        return true;
    }

    void MotionEstimation::shutdown() {
        if (m_motionTarget.fbo != 0) glDeleteFramebuffers(1, &m_motionTarget.fbo);
        if (m_motionTarget.texture != 0) glDeleteTextures(1, &m_motionTarget.texture);
        m_motionTarget = {};
        destroyProgram(m_program);
    }

    void MotionEstimation::setConfig(MotionEstimationConfig const& config) {
        m_config = sanitize(config);
    }

    GLuint MotionEstimation::estimate(
        GLuint forwardFlowTexture,
        GLuint backwardFlowTexture,
        int width,
        int height,
        GLuint engineMotionTexture,
        GLuint depthTexture
    ) {
        if (!m_program || forwardFlowTexture == 0 || backwardFlowTexture == 0 || width <= 0 || height <= 0) {
            return 0;
        }

        MotionGLGuard guard;
        if (!ensureMotionTarget(m_motionTarget, width, height)) {
            return 0;
        }

        glDisable(GL_BLEND);
        glDisable(GL_SCISSOR_TEST);
        glBindFramebuffer(GL_FRAMEBUFFER, m_motionTarget.fbo);
        glViewport(0, 0, width, height);

        m_program->use();
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, forwardFlowTexture);
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, backwardFlowTexture);
        if (engineMotionTexture != 0) {
            glActiveTexture(GL_TEXTURE2);
            glBindTexture(GL_TEXTURE_2D, engineMotionTexture);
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
        m_program->setUniformLocationWith1f(m_engineTrustLoc, m_config.engineVectorTrust);
        m_program->setUniformLocationWith1f(m_spatialSmoothingLoc, m_config.spatialSmoothing);
        m_program->setUniformLocationWith1f(m_depthSensitivityLoc, m_config.depthSensitivity);
        m_program->setUniformLocationWith1f(m_hasEngineMotionLoc, engineMotionTexture != 0 ? 1.0f : 0.0f);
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

        return m_motionTarget.texture;
    }

} // namespace XIME::Graphics::NGFG
