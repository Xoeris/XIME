#pragma once

#include <XIME/Graphics/GL.hpp>
#include <XIME/Export.hpp>

#include <cstdint>

namespace XIME::Graphics::NGPER::Runtime {

    /**
     * Lightweight OpenGL FBO + Color Texture render target managed by NGPER.
     */
    struct XIME_DLL RenderTarget {
        GLuint fbo = 0;
        GLuint texture = 0;
        int width = 0;
        int height = 0;

        bool isValid() const noexcept {
            return fbo != 0 && texture != 0 && width > 0 && height > 0;
        }
    };

    /**
     * RAII OpenGL state guard for safe offscreen passes inside a host renderer.
     */
    class XIME_DLL GLStateScope {
    public:
        GLStateScope();
        ~GLStateScope();

        GLStateScope(GLStateScope const&) = delete;
        GLStateScope& operator=(GLStateScope const&) = delete;

    private:
        GLint m_prevFBO = 0;
        GLint m_prevViewport[4] = {0, 0, 0, 0};
        GLint m_prevProgram = 0;
        GLint m_prevActiveTexture = GL_TEXTURE0;
        GLint m_prevTexture2D = 0;
        GLint m_prevArrayBuffer = 0;
        GLint m_prevBlendSrcRGB = GL_ONE;
        GLint m_prevBlendDstRGB = GL_ZERO;
        GLint m_prevBlendSrcAlpha = GL_ONE;
        GLint m_prevBlendDstAlpha = GL_ZERO;
        GLboolean m_prevBlend = GL_FALSE;
        GLboolean m_prevScissor = GL_FALSE;
    };

    /**
     * XIME.Graphics.NGPER.Runtime.GPUAcceleration
     *
     * Shared cross-platform OpenGL / GLES utilities for NGPER passes:
     * shader compilation, FBO render-target management, and fullscreen quad drawing.
     */
    class XIME_DLL GPUAcceleration {
    public:
        /// Standard NDC fullscreen vertex shader compatible with GL 2.1+ and GLES 2.0+.
        static char const* fullscreenVertexShader() noexcept;

        /// Compile and link a fullscreen shader pass using fullscreenVertexShader().
        static XIME::Graphics::RHI::GLES::Program* compileFullscreenProgram(
            char const* fragmentSource,
            char const* debugName
        );

        /// Ensure a RenderTarget matches (width, height) and linear/nearest filtering.
        static bool ensureRenderTarget(
            RenderTarget& target,
            int width,
            int height,
            bool linearFilter = true
        );

        /// Destroy a RenderTarget's FBO and texture.
        static void destroyRenderTarget(RenderTarget& target);

        /// Bind a RenderTarget as the active framebuffer and set viewport.
        static void bindRenderTarget(RenderTarget const& target);

        /// Bind a 2D texture to the given texture unit (0..7).
        static void bindTextureUnit(GLuint texture, int unit);

        /// Draw a fullscreen NDC triangle strip (-1..1, UV 0..1).
        static void drawFullscreenQuad();

        /// Blit/copy a texture directly to the currently bound framebuffer/viewport.
        static void blitToCurrentFramebuffer(GLuint texture, int viewportX, int viewportY, int viewportW, int viewportH);
    };

} // namespace XIME::Graphics::NGPER::Runtime
