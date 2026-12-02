#pragma once

#include <XIME/Graphics/GL.hpp>
#include <XIME/Export.hpp>
#include <XIME/Shader/Blur/GlassConfig.hpp>

#include <vector>

namespace XIME::Graphics::Blur {

    /**
     * XIME.Shader.Blur.Glass
     *
     * Cross-platform Dual Kawase blur + frosted glass composite pipeline
     * for UI backdrops.
     */
    class XIME_DLL Glass {
    public:
        Glass();
        ~Glass();

        Glass(Glass const&) = delete;
        Glass& operator=(Glass const&) = delete;
        Glass(Glass&& other) noexcept;
        Glass& operator=(Glass&& other) noexcept;

        /// Compile shaders and initialize internal pipeline resources.
        bool init(GlassConfig const& config = {});

        /// Release all OpenGL FBOs, textures, and shader programs.
        void shutdown();

        /// Returns true if shaders are compiled and ready to run.
        bool isInitialized() const noexcept;

        /// Update glass blur parameters (rebuilds FBO pyramid lazily if needed).
        void setConfig(GlassConfig const& config);

        /// Access the current pipeline configuration.
        GlassConfig const& getConfig() const noexcept;

        /**
         * Run the Dual Kawase blur chain on an existing OpenGL texture.
         *
         * @param sourceTexture  GL_TEXTURE_2D handle to blur.
         * @param sourceWidth    Source texture width in pixels.
         * @param sourceHeight   Source texture height in pixels.
         * @return               Output blurred GL_TEXTURE_2D handle, or 0 on failure.
         */
        GLuint process(GLuint sourceTexture, int sourceWidth, int sourceHeight);

        /**
         * Capture a region from the currently bound framebuffer (e.g., screen)
         * via glCopyTexSubImage2D and immediately run the Dual Kawase blur chain.
         *
         * @param pixelX       Left edge in framebuffer pixels.
         * @param pixelY       Bottom edge in framebuffer pixels.
         * @param pixelWidth   Region width in framebuffer pixels.
         * @param pixelHeight  Region height in framebuffer pixels.
         * @return             Output blurred GL_TEXTURE_2D handle, or 0 on failure.
         */
        GLuint processFromFramebuffer(int pixelX, int pixelY, int pixelWidth, int pixelHeight);

        /**
         * Render the frosted glass composite pass as a quad (0, 0) -> (width, height)
         * transformed by a caller-supplied matrix.
         *
         * @param mvp             16 floats, column-major model-view-projection matrix.
         * @param width           Quad width in model units.
         * @param height          Quad height in model units.
         * @param blurredTexture  Optional override texture (defaults to getOutputTexture()).
         */
        void renderComposite(float const* mvp, float width, float height, GLuint blurredTexture = 0);

        /**
         * Render the frosted glass composite pass as a fullscreen NDC quad
         * into the currently bound framebuffer.
         *
         * @param viewportWidth   Target width in pixels (used for SDF corner/border scaling).
         * @param viewportHeight  Target height in pixels.
         * @param blurredTexture  Optional override texture (defaults to getOutputTexture()).
         */
        void renderCompositeFullscreen(int viewportWidth, int viewportHeight, GLuint blurredTexture = 0);

        /**
         * One-call Backdrop helper: captures the active framebuffer viewport,
         * runs the Dual Kawase blur chain, and renders the frosted glass
         * composite fullscreen with the given opacity (0.0..1.0).
         *
         * @param opacity  Backdrop blend opacity (e.g., animated from popup layer opacity).
         */
        void renderBackdrop(float opacity = 1.0f);

        /// Returns the blurred GL_TEXTURE_2D handle from the latest process() call.
        GLuint getOutputTexture() const noexcept;

        /// Returns the width in pixels of the latest blurred output texture.
        int getOutputWidth() const noexcept;

        /// Returns the height in pixels of the latest blurred output texture.
        int getOutputHeight() const noexcept;

    private:
        struct PassTarget {
            GLuint fbo = 0;
            GLuint texture = 0;
            int width = 0;
            int height = 0;
        };

        bool compileShaders();
        bool ensureTargets(int sourceWidth, int sourceHeight);
        bool ensureCaptureTexture(int width, int height);
        void destroyTargets();
        void destroyCaptureTexture();
        void drawFullscreenQuad() const;
        void bindCompositeUniforms(
            XIME::Graphics::RHI::GLES::Program* program,
            GLuint texture,
            float sizeX,
            float sizeY
        ) const;

        GlassConfig m_config;
        bool m_initialized = false;

        XIME::Graphics::RHI::GLES::Program* m_downsampleProgram = nullptr;
        XIME::Graphics::RHI::GLES::Program* m_upsampleProgram = nullptr;
        XIME::Graphics::RHI::GLES::Program* m_compositeProgram = nullptr;
        XIME::Graphics::RHI::GLES::Program* m_compositeFullscreenProgram = nullptr;

        // Cached uniform locations
        GLint m_downHalfPixelLoc = -1;
        GLint m_downOffsetLoc = -1;

        GLint m_upHalfPixelLoc = -1;
        GLint m_upOffsetLoc = -1;

        // Ping-pong pyramid targets (level 0 = highest res, level N = lowest res)
        std::vector<PassTarget> m_targets;
        int m_cachedSourceWidth = 0;
        int m_cachedSourceHeight = 0;
        int m_cachedIterations = 0;
        float m_cachedDownsampleScale = 0.0f;

        // Optional screen-capture texture for processFromFramebuffer()
        GLuint m_captureTexture = 0;
        int m_captureWidth = 0;
        int m_captureHeight = 0;

        GLuint m_outputTexture = 0;
        int m_outputWidth = 0;
        int m_outputHeight = 0;
    };

} // namespace XIME::Graphics::Blur

namespace XIME::Shader {

    namespace Blur = XIME::Graphics::Blur; // the name before the move; see Migration-Compatibility.md

} // namespace XIME::Shader
