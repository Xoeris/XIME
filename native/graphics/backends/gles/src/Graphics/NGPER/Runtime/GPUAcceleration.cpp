#include <XIME/Graphics/NGPER/Runtime/GPUAcceleration.hpp>

using namespace XIME::Graphics::RHI::GLES;

namespace XIME::Graphics::NGPER::Runtime {

    namespace {

        constexpr char const* kNGPERFullscreenVert = R"(
attribute vec4 a_position;
attribute vec2 a_texCoord;

#ifdef GL_ES
varying highp vec2 v_texCoord;
#else
varying vec2 v_texCoord;
#endif

void main() {
    gl_Position = a_position;
    v_texCoord = a_texCoord;
}
)";

        constexpr char const* kBlitFrag = R"(
#ifdef GL_ES
precision highp float;
#endif

varying vec2 v_texCoord;
uniform sampler2D u_texture;

void main() {
    gl_FragColor = texture2D(u_texture, v_texCoord);
}
)";

    } // namespace

    GLStateScope::GLStateScope() {
        glGetIntegerv(GL_FRAMEBUFFER_BINDING, &m_prevFBO);
        glGetIntegerv(GL_VIEWPORT, m_prevViewport);
        glGetIntegerv(GL_CURRENT_PROGRAM, &m_prevProgram);
        glGetIntegerv(GL_ACTIVE_TEXTURE, &m_prevActiveTexture);
        glGetIntegerv(GL_TEXTURE_BINDING_2D, &m_prevTexture2D);
        glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &m_prevArrayBuffer);
        glGetIntegerv(GL_BLEND_SRC_RGB, &m_prevBlendSrcRGB);
        glGetIntegerv(GL_BLEND_DST_RGB, &m_prevBlendDstRGB);
        glGetIntegerv(GL_BLEND_SRC_ALPHA, &m_prevBlendSrcAlpha);
        glGetIntegerv(GL_BLEND_DST_ALPHA, &m_prevBlendDstAlpha);
        m_prevBlend = glIsEnabled(GL_BLEND);
        m_prevScissor = glIsEnabled(GL_SCISSOR_TEST);
    }

    GLStateScope::~GLStateScope() {
        glBindFramebuffer(GL_FRAMEBUFFER, static_cast<GLuint>(m_prevFBO));
        glViewport(m_prevViewport[0], m_prevViewport[1], m_prevViewport[2], m_prevViewport[3]);

        glBindBuffer(GL_ARRAY_BUFFER, static_cast<GLuint>(m_prevArrayBuffer));

        glActiveTexture(static_cast<GLenum>(m_prevActiveTexture));
        glBindTexture(GL_TEXTURE_2D, static_cast<GLuint>(m_prevTexture2D));

        glBlendFuncSeparate(
            static_cast<GLenum>(m_prevBlendSrcRGB),
            static_cast<GLenum>(m_prevBlendDstRGB),
            static_cast<GLenum>(m_prevBlendSrcAlpha),
            static_cast<GLenum>(m_prevBlendDstAlpha)
        );

        if (m_prevBlend) {
            glEnable(GL_BLEND);
        } else {
            glDisable(GL_BLEND);
        }

        if (m_prevScissor) {
            glEnable(GL_SCISSOR_TEST);
        } else {
            glDisable(GL_SCISSOR_TEST);
        }

        useProgram(static_cast<GLuint>(m_prevProgram));
    }

    char const* GPUAcceleration::fullscreenVertexShader() noexcept {
        return kNGPERFullscreenVert;
    }

    Program* GPUAcceleration::compileFullscreenProgram(
        char const* fragmentSource,
        char const* debugName
    ) {
        auto* program = new Program();
        if (!program->initWithVertexShaderByteArray(kNGPERFullscreenVert, fragmentSource)) {
            logError(
                "[XIME.Graphics.NGPER] Failed to compile '{}' shader.\nVert: {}\nFrag: {}",
                debugName,
                program->vertexShaderLog() ? program->vertexShaderLog() : "(none)",
                program->fragmentShaderLog() ? program->fragmentShaderLog() : "(none)"
            );
            delete program;
            return nullptr;
        }

        program->addAttribute(kAttributePosition, kVertexPosition);
        program->addAttribute(kAttributeTexCoord, kVertexTexCoord);

        if (!program->link()) {
            logError(
                "[XIME.Graphics.NGPER] Failed to link '{}' shader.\nLog: {}",
                debugName,
                program->programLog() ? program->programLog() : "(none)"
            );
            delete program;
            return nullptr;
        }

        program->use();

        GLint tex0 = program->getUniformLocationForName("u_texture");
        if (tex0 != -1) {
            program->setUniformLocationWith1i(tex0, 0);
        }
        return program;
    }

    bool GPUAcceleration::ensureRenderTarget(
        RenderTarget& target,
        int width,
        int height,
        bool linearFilter
    ) {
        if (width <= 0 || height <= 0) {
            return false;
        }

        if (target.isValid() && target.width == width && target.height == height) {
            return true;
        }

        destroyRenderTarget(target);

        GLint filter = linearFilter ? GL_LINEAR : GL_NEAREST;

        glGenTextures(1, &target.texture);
        glBindTexture(GL_TEXTURE_2D, target.texture);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, filter);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);

        glGenFramebuffers(1, &target.fbo);
        glBindFramebuffer(GL_FRAMEBUFFER, target.fbo);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, target.texture, 0);

        GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        if (status != GL_FRAMEBUFFER_COMPLETE) {
            logError(
                "[XIME.Graphics.NGPER] Incomplete FBO ({}x{}), status=0x{:x}",
                width, height, static_cast<unsigned int>(status)
            );
            destroyRenderTarget(target);
            return false;
        }

        target.width = width;
        target.height = height;
        return true;
    }

    void GPUAcceleration::destroyRenderTarget(RenderTarget& target) {
        if (target.fbo != 0) {
            glDeleteFramebuffers(1, &target.fbo);
            target.fbo = 0;
        }
        if (target.texture != 0) {
            glDeleteTextures(1, &target.texture);
            target.texture = 0;
        }
        target.width = 0;
        target.height = 0;
    }

    void GPUAcceleration::bindRenderTarget(RenderTarget const& target) {
        glBindFramebuffer(GL_FRAMEBUFFER, target.fbo);
        glViewport(0, 0, target.width, target.height);
    }

    void GPUAcceleration::bindTextureUnit(GLuint texture, int unit) {
        glActiveTexture(static_cast<GLenum>(GL_TEXTURE0 + unit));
        glBindTexture(GL_TEXTURE_2D, texture);
    }

    void GPUAcceleration::drawFullscreenQuad() {
        static constexpr GLfloat kQuadVerts[] = {
            -1.0f, -1.0f,
             1.0f, -1.0f,
            -1.0f,  1.0f,
             1.0f,  1.0f,
        };
        static constexpr GLfloat kQuadUVs[] = {
            0.0f, 0.0f,
            1.0f, 0.0f,
            0.0f, 1.0f,
            1.0f, 1.0f,
        };

        glBindBuffer(GL_ARRAY_BUFFER, 0);
        enableVertexAttribs(kVertexFlagPosition | kVertexFlagTexCoord);
        glVertexAttribPointer(kVertexPosition, 2, GL_FLOAT, GL_FALSE, 0, kQuadVerts);
        glVertexAttribPointer(kVertexTexCoord, 2, GL_FLOAT, GL_FALSE, 0, kQuadUVs);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    void GPUAcceleration::blitToCurrentFramebuffer(
        GLuint texture,
        int viewportX,
        int viewportY,
        int viewportW,
        int viewportH
    ) {
        if (texture == 0 || viewportW <= 0 || viewportH <= 0) {
            return;
        }

        static Program* s_blitProgram = nullptr;
        if (!s_blitProgram) {
            s_blitProgram = compileFullscreenProgram(kBlitFrag, "NGPERBlit");
            if (!s_blitProgram) return;
        }

        GLStateScope guard;
        glDisable(GL_BLEND);
        glDisable(GL_SCISSOR_TEST);
        glViewport(viewportX, viewportY, viewportW, viewportH);

        s_blitProgram->use();
        bindTextureUnit(texture, 0);
        drawFullscreenQuad();
    }

} // namespace XIME::Graphics::NGPER::Runtime
