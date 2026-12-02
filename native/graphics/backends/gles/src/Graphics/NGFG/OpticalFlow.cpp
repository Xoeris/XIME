#include <XIME/Graphics/NGFG/OpticalFlow.hpp>

#include "Sanitize.hpp"

#include <algorithm>
#include <cmath>

using namespace XIME::Graphics::RHI::GLES;

namespace XIME::Graphics::NGFG {

    namespace {

        constexpr char const* kNGFGVertShader = R"(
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

        constexpr char const* kOpticalFlowFrag =
#include "ngfg_flow.frag.inc"
            ;

        struct NGFGGLGuard {
            GLint fbo = 0;
            GLint vp[4] = {0, 0, 0, 0};
            GLint prog = 0;
            GLint activeTex = GL_TEXTURE0;
            GLint tex2D = 0;
            GLint arrayBuf = 0;
            GLboolean blend = GL_FALSE;
            GLboolean scissor = GL_FALSE;

            NGFGGLGuard() {
                glGetIntegerv(GL_FRAMEBUFFER_BINDING, &fbo);
                glGetIntegerv(GL_VIEWPORT, vp);
                glGetIntegerv(GL_CURRENT_PROGRAM, &prog);
                glGetIntegerv(GL_ACTIVE_TEXTURE, &activeTex);
                glGetIntegerv(GL_TEXTURE_BINDING_2D, &tex2D);
                glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &arrayBuf);
                blend = glIsEnabled(GL_BLEND);
                scissor = glIsEnabled(GL_SCISSOR_TEST);
            }

            ~NGFGGLGuard() {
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

        bool ensureTarget(FrameTarget& target, int width, int height) {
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

        void destroyTarget(FrameTarget& target) {
            if (target.fbo != 0) glDeleteFramebuffers(1, &target.fbo);
            if (target.texture != 0) glDeleteTextures(1, &target.texture);
            target = {};
        }

        void drawQuad() {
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
        }

    } // namespace

    OpticalFlow::~OpticalFlow() {
        shutdown();
    }

    bool OpticalFlow::init(OpticalFlowConfig const& config) {
        shutdown();
        setConfig(config);

        m_flowProgram = new Program();
        if (!m_flowProgram->initWithVertexShaderByteArray(kNGFGVertShader, kOpticalFlowFrag)) {
            logError(
                "[XIME.Graphics.NGFG::OpticalFlow] Failed to compile shader: {}",
                m_flowProgram->fragmentShaderLog() ? m_flowProgram->fragmentShaderLog() : "(none)"
            );
            delete m_flowProgram;
            m_flowProgram = nullptr;
            return false;
        }

        m_flowProgram->addAttribute(kAttributePosition, kVertexPosition);
        m_flowProgram->addAttribute(kAttributeTexCoord, kVertexTexCoord);
        if (!m_flowProgram->link()) {
            logError("[XIME.Graphics.NGFG::OpticalFlow] Failed to link shader");
            delete m_flowProgram;
            m_flowProgram = nullptr;
            return false;
        }

        m_flowProgram->use();
        m_flowProgram->setUniformLocationWith1i(m_flowProgram->getUniformLocationForName("u_srcTexture"), 0);
        m_flowProgram->setUniformLocationWith1i(m_flowProgram->getUniformLocationForName("u_dstTexture"), 1);
        m_flowProgram->setUniformLocationWith1i(m_flowProgram->getUniformLocationForName("u_depthTexture"), 2);

        m_texelSizeLoc = m_flowProgram->getUniformLocationForName("u_texelSize");
        m_maxDispLoc = m_flowProgram->getUniformLocationForName("u_maxDisplacement");
        m_regularizationLoc = m_flowProgram->getUniformLocationForName("u_regularization");
        m_hasDepthLoc = m_flowProgram->getUniformLocationForName("u_hasDepth");
        return true;
    }

    void OpticalFlow::shutdown() {
        destroyTarget(m_forwardTarget);
        destroyTarget(m_backwardTarget);
        destroyProgram(m_flowProgram);
    }

    void OpticalFlow::setConfig(OpticalFlowConfig const& config) {
        m_config = sanitize(config);
    }

    GLuint OpticalFlow::compute(
        GLuint prevTexture,
        GLuint currTexture,
        int width,
        int height,
        GLuint depthTexture
    ) {
        if (!m_flowProgram || prevTexture == 0 || currTexture == 0 || width <= 0 || height <= 0) {
            return 0;
        }

        int outW = std::max(2, static_cast<int>(std::round(width * m_config.fieldScale)));
        int outH = std::max(2, static_cast<int>(std::round(height * m_config.fieldScale)));

        NGFGGLGuard guard;
        if (!ensureTarget(m_forwardTarget, outW, outH) || !ensureTarget(m_backwardTarget, outW, outH)) {
            return 0;
        }

        glDisable(GL_BLEND);
        glDisable(GL_SCISSOR_TEST);
        m_flowProgram->use();
        m_flowProgram->setUniformLocationWith2f(
            m_texelSizeLoc,
            1.0f / static_cast<float>(width),
            1.0f / static_cast<float>(height)
        );
        m_flowProgram->setUniformLocationWith1f(m_maxDispLoc, m_config.maxDisplacement);
        m_flowProgram->setUniformLocationWith1f(m_regularizationLoc, m_config.regularization);
        m_flowProgram->setUniformLocationWith1f(m_hasDepthLoc, depthTexture != 0 ? 1.0f : 0.0f);

        if (depthTexture != 0) {
            glActiveTexture(GL_TEXTURE2);
            glBindTexture(GL_TEXTURE_2D, depthTexture);
        }

        // Pass 1: Forward flow (prev -> curr)
        glBindFramebuffer(GL_FRAMEBUFFER, m_forwardTarget.fbo);
        glViewport(0, 0, outW, outH);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, prevTexture);
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, currTexture);
        drawQuad();

        // Pass 2: Backward flow (curr -> prev)
        glBindFramebuffer(GL_FRAMEBUFFER, m_backwardTarget.fbo);
        glViewport(0, 0, outW, outH);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, currTexture);
        glActiveTexture(GL_TEXTURE1);
        glBindTexture(GL_TEXTURE_2D, prevTexture);
        drawQuad();

        return m_forwardTarget.texture;
    }

} // namespace XIME::Graphics::NGFG
