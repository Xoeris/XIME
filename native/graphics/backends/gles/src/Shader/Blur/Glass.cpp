#include <XIME/Shader/Blur/Glass.hpp>

#include "Blur/GlassPlan.hpp"

#include <algorithm>
#include <cmath>

using namespace XIME::Graphics::RHI::GLES;

namespace XIME::Graphics::Blur {

    namespace {

        constexpr char const* kFullscreenVertShader = R"(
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

        constexpr char const* kNodeVertShader = R"(
uniform mat4 u_mvp;
attribute vec4 a_position;
attribute vec2 a_texCoord;

#ifdef GL_ES
varying mediump vec2 v_texCoord;
#else
varying vec2 v_texCoord;
#endif

void main() {
    gl_Position = u_mvp * a_position;
    v_texCoord = a_texCoord;
}
)";

        constexpr char const* kDownsampleFragShader =
#include "glass_downsample.frag.inc"
            ;


        constexpr char const* kUpsampleFragShader =
#include "glass_upsample.frag.inc"
            ;


        constexpr char const* kGlassCompositeFragShader =
#include "glass_composite.frag.inc"
            ;


        struct GLStateGuard {
            GLint prevFBO = 0;
            GLint prevViewport[4] = {0, 0, 0, 0};
            GLint prevProgram = 0;
            GLint prevActiveTexture = GL_TEXTURE0;
            GLint prevTexture2D = 0;
            GLint prevArrayBuffer = 0;
            GLint prevBlendSrcRGB = GL_ONE;
            GLint prevBlendDstRGB = GL_ZERO;
            GLint prevBlendSrcAlpha = GL_ONE;
            GLint prevBlendDstAlpha = GL_ZERO;
            GLboolean prevBlend = GL_FALSE;
            GLboolean prevScissor = GL_FALSE;

            GLStateGuard() {
                glGetIntegerv(GL_FRAMEBUFFER_BINDING, &prevFBO);
                glGetIntegerv(GL_VIEWPORT, prevViewport);
                glGetIntegerv(GL_CURRENT_PROGRAM, &prevProgram);
                glGetIntegerv(GL_ACTIVE_TEXTURE, &prevActiveTexture);
                glGetIntegerv(GL_TEXTURE_BINDING_2D, &prevTexture2D);
                glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &prevArrayBuffer);
                glGetIntegerv(GL_BLEND_SRC_RGB, &prevBlendSrcRGB);
                glGetIntegerv(GL_BLEND_DST_RGB, &prevBlendDstRGB);
                glGetIntegerv(GL_BLEND_SRC_ALPHA, &prevBlendSrcAlpha);
                glGetIntegerv(GL_BLEND_DST_ALPHA, &prevBlendDstAlpha);
                prevBlend = glIsEnabled(GL_BLEND);
                prevScissor = glIsEnabled(GL_SCISSOR_TEST);
            }

            ~GLStateGuard() {
                glBindFramebuffer(GL_FRAMEBUFFER, static_cast<GLuint>(prevFBO));
                glViewport(prevViewport[0], prevViewport[1], prevViewport[2], prevViewport[3]);

                glBindBuffer(GL_ARRAY_BUFFER, static_cast<GLuint>(prevArrayBuffer));

                glActiveTexture(static_cast<GLenum>(prevActiveTexture));
                glBindTexture(GL_TEXTURE_2D, static_cast<GLuint>(prevTexture2D));

                glBlendFuncSeparate(
                    static_cast<GLenum>(prevBlendSrcRGB),
                    static_cast<GLenum>(prevBlendDstRGB),
                    static_cast<GLenum>(prevBlendSrcAlpha),
                    static_cast<GLenum>(prevBlendDstAlpha)
                );

                if (prevBlend) {
                    glEnable(GL_BLEND);
                } else {
                    glDisable(GL_BLEND);
                }

                if (prevScissor) {
                    glEnable(GL_SCISSOR_TEST);
                } else {
                    glDisable(GL_SCISSOR_TEST);
                }

                useProgram(static_cast<GLuint>(prevProgram));
            }
        };

        Program* createProgram(char const* vertSrc, char const* fragSrc, char const* label) {
            auto* program = new Program();
            if (!program->initWithVertexShaderByteArray(vertSrc, fragSrc)) {
                logError(
                    "[XIME.Shader.Blur.Glass] Failed to compile '{}' shader.\nVert log: {}\nFrag log: {}",
                    label,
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
                    "[XIME.Shader.Blur.Glass] Failed to link '{}' shader.\nLink log: {}",
                    label,
                    program->programLog() ? program->programLog() : "(none)"
                );
                delete program;
                return nullptr;
            }

            program->use();
            GLint texLoc = program->getUniformLocationForName("u_texture");
            if (texLoc != -1) {
                program->setUniformLocationWith1i(texLoc, 0);
            }
            return program;
        }

    } // namespace

    Glass::Glass() = default;

    Glass::~Glass() {
        shutdown();
    }

    Glass::Glass(Glass&& other) noexcept
        : m_config(other.m_config)
        , m_initialized(other.m_initialized)
        , m_downsampleProgram(other.m_downsampleProgram)
        , m_upsampleProgram(other.m_upsampleProgram)
        , m_compositeProgram(other.m_compositeProgram)
        , m_compositeFullscreenProgram(other.m_compositeFullscreenProgram)
        , m_downHalfPixelLoc(other.m_downHalfPixelLoc)
        , m_downOffsetLoc(other.m_downOffsetLoc)
        , m_upHalfPixelLoc(other.m_upHalfPixelLoc)
        , m_upOffsetLoc(other.m_upOffsetLoc)
        , m_targets(std::move(other.m_targets))
        , m_cachedSourceWidth(other.m_cachedSourceWidth)
        , m_cachedSourceHeight(other.m_cachedSourceHeight)
        , m_cachedIterations(other.m_cachedIterations)
        , m_cachedDownsampleScale(other.m_cachedDownsampleScale)
        , m_captureTexture(other.m_captureTexture)
        , m_captureWidth(other.m_captureWidth)
        , m_captureHeight(other.m_captureHeight)
        , m_outputTexture(other.m_outputTexture)
        , m_outputWidth(other.m_outputWidth)
        , m_outputHeight(other.m_outputHeight) {
        other.m_initialized = false;
        other.m_downsampleProgram = nullptr;
        other.m_upsampleProgram = nullptr;
        other.m_compositeProgram = nullptr;
        other.m_compositeFullscreenProgram = nullptr;
        other.m_captureTexture = 0;
        other.m_captureWidth = 0;
        other.m_captureHeight = 0;
        other.m_outputTexture = 0;
        other.m_outputWidth = 0;
        other.m_outputHeight = 0;
    }

    Glass& Glass::operator=(Glass&& other) noexcept {
        if (this != &other) {
            shutdown();

            m_config = other.m_config;
            m_initialized = other.m_initialized;
            m_downsampleProgram = other.m_downsampleProgram;
            m_upsampleProgram = other.m_upsampleProgram;
            m_compositeProgram = other.m_compositeProgram;
            m_compositeFullscreenProgram = other.m_compositeFullscreenProgram;
            m_downHalfPixelLoc = other.m_downHalfPixelLoc;
            m_downOffsetLoc = other.m_downOffsetLoc;
            m_upHalfPixelLoc = other.m_upHalfPixelLoc;
            m_upOffsetLoc = other.m_upOffsetLoc;
            m_targets = std::move(other.m_targets);
            m_cachedSourceWidth = other.m_cachedSourceWidth;
            m_cachedSourceHeight = other.m_cachedSourceHeight;
            m_cachedIterations = other.m_cachedIterations;
            m_cachedDownsampleScale = other.m_cachedDownsampleScale;
            m_captureTexture = other.m_captureTexture;
            m_captureWidth = other.m_captureWidth;
            m_captureHeight = other.m_captureHeight;
            m_outputTexture = other.m_outputTexture;
            m_outputWidth = other.m_outputWidth;
            m_outputHeight = other.m_outputHeight;

            other.m_initialized = false;
            other.m_downsampleProgram = nullptr;
            other.m_upsampleProgram = nullptr;
            other.m_compositeProgram = nullptr;
            other.m_compositeFullscreenProgram = nullptr;
            other.m_captureTexture = 0;
            other.m_captureWidth = 0;
            other.m_captureHeight = 0;
            other.m_outputTexture = 0;
            other.m_outputWidth = 0;
            other.m_outputHeight = 0;
        }
        return *this;
    }

    bool Glass::init(GlassConfig const& config) {
        shutdown();
        m_config = sanitizeConfig(config);

        if (!compileShaders()) {
            shutdown();
            return false;
        }

        m_initialized = true;
        return true;
    }

    void Glass::shutdown() {
        destroyTargets();
        destroyCaptureTexture();

        destroyProgram(m_downsampleProgram);
        destroyProgram(m_upsampleProgram);
        destroyProgram(m_compositeProgram);
        destroyProgram(m_compositeFullscreenProgram);

        m_downHalfPixelLoc = -1;
        m_downOffsetLoc = -1;
        m_upHalfPixelLoc = -1;
        m_upOffsetLoc = -1;

        m_outputTexture = 0;
        m_outputWidth = 0;
        m_outputHeight = 0;
        m_initialized = false;
    }

    bool Glass::isInitialized() const noexcept {
        return m_initialized;
    }

    void Glass::setConfig(GlassConfig const& config) {
        m_config = sanitizeConfig(config);
    }

    GlassConfig const& Glass::getConfig() const noexcept {
        return m_config;
    }

    bool Glass::compileShaders() {
        m_downsampleProgram = createProgram(kFullscreenVertShader, kDownsampleFragShader, "GlassDownsample");
        if (!m_downsampleProgram) return false;

        m_upsampleProgram = createProgram(kFullscreenVertShader, kUpsampleFragShader, "GlassUpsample");
        if (!m_upsampleProgram) return false;

        m_compositeProgram = createProgram(kNodeVertShader, kGlassCompositeFragShader, "GlassComposite");
        if (!m_compositeProgram) return false;

        m_compositeFullscreenProgram = createProgram(kFullscreenVertShader, kGlassCompositeFragShader, "GlassCompositeFullscreen");
        if (!m_compositeFullscreenProgram) return false;

        m_downHalfPixelLoc = m_downsampleProgram->getUniformLocationForName("u_halfPixel");
        m_downOffsetLoc = m_downsampleProgram->getUniformLocationForName("u_offset");

        m_upHalfPixelLoc = m_upsampleProgram->getUniformLocationForName("u_halfPixel");
        m_upOffsetLoc = m_upsampleProgram->getUniformLocationForName("u_offset");

        return true;
    }

    void Glass::destroyTargets() {
        for (auto& target : m_targets) {
            if (target.fbo != 0) {
                glDeleteFramebuffers(1, &target.fbo);
                target.fbo = 0;
            }
            if (target.texture != 0) {
                glDeleteTextures(1, &target.texture);
                target.texture = 0;
            }
        }
        m_targets.clear();
        m_cachedSourceWidth = 0;
        m_cachedSourceHeight = 0;
        m_cachedIterations = 0;
        m_cachedDownsampleScale = 0.0f;
    }

    void Glass::destroyCaptureTexture() {
        if (m_captureTexture != 0) {
            glDeleteTextures(1, &m_captureTexture);
            m_captureTexture = 0;
        }
        m_captureWidth = 0;
        m_captureHeight = 0;
    }

    bool Glass::ensureTargets(int sourceWidth, int sourceHeight) {
        if (sourceWidth <= 0 || sourceHeight <= 0) {
            return false;
        }

        bool needsRebuild = m_targets.empty()
            || m_cachedSourceWidth != sourceWidth
            || m_cachedSourceHeight != sourceHeight
            || m_cachedIterations != m_config.iterations
            || std::abs(m_cachedDownsampleScale - m_config.downsampleScale) > 0.0001f;

        if (!needsRebuild) {
            return true;
        }

        destroyTargets();

        auto const sizes = glassLevels(m_config, sourceWidth, sourceHeight);
        int const levelCount = static_cast<int>(sizes.size());
        m_targets.resize(sizes.size());

        for (int i = 0; i < levelCount; ++i) {
            auto& target = m_targets[static_cast<size_t>(i)];
            auto const [w, h] = sizes[static_cast<size_t>(i)];
            target.width = w;
            target.height = h;

            glGenTextures(1, &target.texture);
            glBindTexture(GL_TEXTURE_2D, target.texture);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
            glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
            glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);

            glGenFramebuffers(1, &target.fbo);
            glBindFramebuffer(GL_FRAMEBUFFER, target.fbo);
            glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, target.texture, 0);

            GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
            if (status != GL_FRAMEBUFFER_COMPLETE) {
                logError(
                    "[XIME.Shader.Blur.Glass] Incomplete FBO at level {} ({}x{}), status=0x{:x}",
                    i, w, h, static_cast<unsigned int>(status)
                );
                destroyTargets();
                return false;
            }
        }

        m_cachedSourceWidth = sourceWidth;
        m_cachedSourceHeight = sourceHeight;
        m_cachedIterations = m_config.iterations;
        m_cachedDownsampleScale = m_config.downsampleScale;
        return true;
    }

    bool Glass::ensureCaptureTexture(int width, int height) {
        if (width <= 0 || height <= 0) {
            return false;
        }

        if (m_captureTexture != 0 && m_captureWidth == width && m_captureHeight == height) {
            return true;
        }

        destroyCaptureTexture();

        glGenTextures(1, &m_captureTexture);
        glBindTexture(GL_TEXTURE_2D, m_captureTexture);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, nullptr);

        m_captureWidth = width;
        m_captureHeight = height;
        return true;
    }

    void Glass::drawFullscreenQuad() const {
        static constexpr GLfloat kQuadVertices[] = {
            -1.0f, -1.0f,
             1.0f, -1.0f,
            -1.0f,  1.0f,
             1.0f,  1.0f,
        };
        static constexpr GLfloat kQuadTexCoords[] = {
            0.0f, 0.0f,
            1.0f, 0.0f,
            0.0f, 1.0f,
            1.0f, 1.0f,
        };

        glBindBuffer(GL_ARRAY_BUFFER, 0);
        enableVertexAttribs(kVertexFlagPosition | kVertexFlagTexCoord);
        glVertexAttribPointer(kVertexPosition, 2, GL_FLOAT, GL_FALSE, 0, kQuadVertices);
        glVertexAttribPointer(kVertexTexCoord, 2, GL_FLOAT, GL_FALSE, 0, kQuadTexCoords);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    GLuint Glass::process(GLuint sourceTexture, int sourceWidth, int sourceHeight) {
        if (!m_initialized || sourceTexture == 0 || sourceWidth <= 0 || sourceHeight <= 0) {
            return 0;
        }

        GLStateGuard guard;

        if (!ensureTargets(sourceWidth, sourceHeight)) {
            return 0;
        }

        glDisable(GL_BLEND);
        glDisable(GL_SCISSOR_TEST);
        glActiveTexture(GL_TEXTURE0);

        // --- Downsample Pyramid ---
        m_downsampleProgram->use();

        GLuint currentTex = sourceTexture;
        int currentW = sourceWidth;
        int currentH = sourceHeight;

        for (size_t i = 0; i < m_targets.size(); ++i) {
            auto const& dst = m_targets[i];
            glBindFramebuffer(GL_FRAMEBUFFER, dst.fbo);
            glViewport(0, 0, dst.width, dst.height);

            glBindTexture(GL_TEXTURE_2D, currentTex);
            m_downsampleProgram->setUniformLocationWith2f(
                m_downHalfPixelLoc,
                0.5f / static_cast<float>(currentW),
                0.5f / static_cast<float>(currentH)
            );
            m_downsampleProgram->setUniformLocationWith1f(m_downOffsetLoc, m_config.radius);

            drawFullscreenQuad();

            currentTex = dst.texture;
            currentW = dst.width;
            currentH = dst.height;
        }

        // --- Upsample Pyramid ---
        m_upsampleProgram->use();

        for (size_t i = m_targets.size() - 1; i > 0; --i) {
            auto const& src = m_targets[i];
            auto const& dst = m_targets[i - 1];

            glBindFramebuffer(GL_FRAMEBUFFER, dst.fbo);
            glViewport(0, 0, dst.width, dst.height);

            glBindTexture(GL_TEXTURE_2D, src.texture);
            m_upsampleProgram->setUniformLocationWith2f(
                m_upHalfPixelLoc,
                0.5f / static_cast<float>(dst.width),
                0.5f / static_cast<float>(dst.height)
            );
            m_upsampleProgram->setUniformLocationWith1f(m_upOffsetLoc, m_config.radius);

            drawFullscreenQuad();
        }

        m_outputTexture = m_targets[0].texture;
        m_outputWidth = m_targets[0].width;
        m_outputHeight = m_targets[0].height;
        return m_outputTexture;
    }

    GLuint Glass::processFromFramebuffer(int pixelX, int pixelY, int pixelWidth, int pixelHeight) {
        if (!m_initialized || pixelWidth <= 0 || pixelHeight <= 0) {
            return 0;
        }

        {
            GLStateGuard captureGuard;
            glActiveTexture(GL_TEXTURE0);
            if (!ensureCaptureTexture(pixelWidth, pixelHeight)) {
                return 0;
            }
            glBindTexture(GL_TEXTURE_2D, m_captureTexture);
            glCopyTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, pixelX, pixelY, pixelWidth, pixelHeight);
        }

        return process(m_captureTexture, pixelWidth, pixelHeight);
    }

    void Glass::bindCompositeUniforms(
        Program* program,
        GLuint texture,
        float sizeX,
        float sizeY
    ) const {
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, texture);

        program->setUniformLocationWith4f(
            program->getUniformLocationForName("u_tintColor"),
            m_config.tintColor.r,
            m_config.tintColor.g,
            m_config.tintColor.b,
            m_config.tintColor.a
        );
        program->setUniformLocationWith1f(
            program->getUniformLocationForName("u_saturation"),
            m_config.saturation
        );
        program->setUniformLocationWith1f(
            program->getUniformLocationForName("u_brightness"),
            m_config.brightness
        );
        program->setUniformLocationWith1f(
            program->getUniformLocationForName("u_noiseIntensity"),
            m_config.noiseIntensity
        );
        program->setUniformLocationWith2f(
            program->getUniformLocationForName("u_size"),
            std::max(1.0f, sizeX),
            std::max(1.0f, sizeY)
        );
        program->setUniformLocationWith1f(
            program->getUniformLocationForName("u_cornerRadius"),
            m_config.cornerRadius
        );
        program->setUniformLocationWith4f(
            program->getUniformLocationForName("u_borderColor"),
            m_config.borderColor.r,
            m_config.borderColor.g,
            m_config.borderColor.b,
            m_config.borderColor.a
        );
        program->setUniformLocationWith1f(
            program->getUniformLocationForName("u_borderWidth"),
            m_config.borderWidth
        );
        program->setUniformLocationWith1f(
            program->getUniformLocationForName("u_opacity"),
            m_config.opacity
        );
    }

    void Glass::renderComposite(float const* mvp, float width, float height, GLuint blurredTexture) {
        GLuint tex = blurredTexture != 0 ? blurredTexture : m_outputTexture;
        if (!m_initialized || !mvp || tex == 0 || width <= 0.0f || height <= 0.0f) {
            return;
        }

        GLStateGuard guard;

        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);

        m_compositeProgram->use();
        glUniformMatrix4fv(m_compositeProgram->getUniformLocationForName("u_mvp"), 1, GL_FALSE, mvp);
        bindCompositeUniforms(m_compositeProgram, tex, width, height);

        GLfloat const vertices[] = {
            0.0f,  0.0f,
            width, 0.0f,
            0.0f,  height,
            width, height,
        };
        static constexpr GLfloat kTexCoords[] = {
            0.0f, 0.0f,
            1.0f, 0.0f,
            0.0f, 1.0f,
            1.0f, 1.0f,
        };

        glBindBuffer(GL_ARRAY_BUFFER, 0);
        enableVertexAttribs(kVertexFlagPosition | kVertexFlagTexCoord);
        glVertexAttribPointer(kVertexPosition, 2, GL_FLOAT, GL_FALSE, 0, vertices);
        glVertexAttribPointer(kVertexTexCoord, 2, GL_FLOAT, GL_FALSE, 0, kTexCoords);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
    }

    void Glass::renderCompositeFullscreen(int viewportWidth, int viewportHeight, GLuint blurredTexture) {
        GLuint tex = blurredTexture != 0 ? blurredTexture : m_outputTexture;
        if (!m_initialized || tex == 0 || viewportWidth <= 0 || viewportHeight <= 0) {
            return;
        }

        GLStateGuard guard;

        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);

        m_compositeFullscreenProgram->use();
        bindCompositeUniforms(
            m_compositeFullscreenProgram,
            tex,
            static_cast<float>(viewportWidth),
            static_cast<float>(viewportHeight)
        );

        drawFullscreenQuad();
    }

    void Glass::renderBackdrop(float opacity) {
        if (!m_initialized || opacity <= 0.001f) {
            return;
        }

        GLint viewport[4] = {0, 0, 0, 0};
        glGetIntegerv(GL_VIEWPORT, viewport);
        if (viewport[2] <= 0 || viewport[3] <= 0) {
            return;
        }

        GLuint blurred = processFromFramebuffer(viewport[0], viewport[1], viewport[2], viewport[3]);
        if (blurred == 0) {
            return;
        }

        float prevOpacity = m_config.opacity;
        m_config.opacity = std::clamp(opacity, 0.0f, 1.0f) * prevOpacity;
        renderCompositeFullscreen(viewport[2], viewport[3], blurred);
        m_config.opacity = prevOpacity;
    }

    GLuint Glass::getOutputTexture() const noexcept {
        return m_outputTexture;
    }

    int Glass::getOutputWidth() const noexcept {
        return m_outputWidth;
    }

    int Glass::getOutputHeight() const noexcept {
        return m_outputHeight;
    }

} // namespace XIME::Graphics::Blur
