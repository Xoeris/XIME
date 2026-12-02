#include <XIME/Graphics/NGFG/NGFG.hpp>

using namespace XIME::Graphics::RHI::GLES;

namespace XIME::Graphics::NGFG {

    namespace {

        constexpr char const* kCopyVert = R"(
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

        constexpr char const* kCopyFrag =
#include "ngfg_copy.frag.inc"
            ;

        struct CopyGLGuard {
            GLint fbo = 0;
            GLint vp[4] = {0, 0, 0, 0};
            GLint prog = 0;
            GLint activeTex = GL_TEXTURE0;
            GLint tex2D = 0;
            GLint arrayBuf = 0;
            GLboolean blend = GL_FALSE;
            GLboolean scissor = GL_FALSE;

            CopyGLGuard() {
                glGetIntegerv(GL_FRAMEBUFFER_BINDING, &fbo);
                glGetIntegerv(GL_VIEWPORT, vp);
                glGetIntegerv(GL_CURRENT_PROGRAM, &prog);
                glGetIntegerv(GL_ACTIVE_TEXTURE, &activeTex);
                glGetIntegerv(GL_TEXTURE_BINDING_2D, &tex2D);
                glGetIntegerv(GL_ARRAY_BUFFER_BINDING, &arrayBuf);
                blend = glIsEnabled(GL_BLEND);
                scissor = glIsEnabled(GL_SCISSOR_TEST);
            }

            ~CopyGLGuard() {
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

        bool ensureFrameTarget(FrameTarget& target, int width, int height) {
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

    FrameGeneration::~FrameGeneration() {
        shutdown();
    }

    bool FrameGeneration::init(FrameGenerationConfig const& config) {
        shutdown();
        m_config = config;

        m_copyProgram = new Program();
        if (!m_copyProgram->initWithVertexShaderByteArray(kCopyVert, kCopyFrag)) {
            logError("[XIME.Graphics.NGFG::FrameGeneration] Failed to compile copy shader");
            delete m_copyProgram;
            m_copyProgram = nullptr;
            return false;
        }
        m_copyProgram->addAttribute(kAttributePosition, kVertexPosition);
        m_copyProgram->addAttribute(kAttributeTexCoord, kVertexTexCoord);
        if (!m_copyProgram->link()) {
            logError("[XIME.Graphics.NGFG::FrameGeneration] Failed to link copy shader");
            delete m_copyProgram;
            m_copyProgram = nullptr;
            return false;
        }
        m_copyProgram->use();
        m_copyProgram->setUniformLocationWith1i(m_copyProgram->getUniformLocationForName("u_texture"), 0);

        bool ok = m_opticalFlow.init(m_config.opticalFlow)
            && m_motionEstimation.init(m_config.motionEstimation)
            && m_frameInterpolation.init(m_config.frameInterpolation);

        if (!ok) {
            logError("[XIME.Graphics.NGFG] Failed to initialize one or more NGFG subsystems");
            shutdown();
            return false;
        }

        m_framePacing.init(m_config.framePacing);
        m_initialized = true;

        logInfo(
            "[XIME.Graphics.NGFG] Initialized (targetRefreshHz={:.1f}, multiplier={}x, maxAddedLatency={:.1f}ms)",
            m_config.framePacing.targetRefreshHz,
            m_config.framePacing.frameMultiplier,
            m_config.framePacing.maxAddedLatencyMs
        );
        return true;
    }

    void FrameGeneration::shutdown() {
        for (auto& target : m_frameHistory) {
            if (target.fbo != 0) glDeleteFramebuffers(1, &target.fbo);
            if (target.texture != 0) glDeleteTextures(1, &target.texture);
            target = {};
        }

        destroyProgram(m_copyProgram);
        m_opticalFlow.shutdown();
        m_motionEstimation.shutdown();
        m_frameInterpolation.shutdown();
        m_framePacing.reset();

        m_currIndex = 0;
        m_hasPrevFrame = false;
        m_hasCurrFrame = false;
        m_lastDepthTexture = 0;
        m_motionTexture = 0;
        m_lastGeneratedTexture = 0;
        m_initialized = false;
    }

    void FrameGeneration::setConfig(FrameGenerationConfig const& config) {
        m_config = config;
        m_opticalFlow.setConfig(m_config.opticalFlow);
        m_motionEstimation.setConfig(m_config.motionEstimation);
        m_frameInterpolation.setConfig(m_config.frameInterpolation);
        m_framePacing.setConfig(m_config.framePacing);
    }

    void FrameGeneration::reset() {
        m_hasPrevFrame = false;
        m_hasCurrFrame = false;
        m_motionTexture = 0;
        m_lastGeneratedTexture = 0;
        m_framePacing.reset();
    }

    bool FrameGeneration::copyTextureToTarget(GLuint srcTexture, FrameTarget& dst, int width, int height) {
        if (!m_copyProgram || srcTexture == 0 || width <= 0 || height <= 0) return false;

        CopyGLGuard guard;
        if (!ensureFrameTarget(dst, width, height)) return false;

        glDisable(GL_BLEND);
        glDisable(GL_SCISSOR_TEST);
        glBindFramebuffer(GL_FRAMEBUFFER, dst.fbo);
        glViewport(0, 0, width, height);

        m_copyProgram->use();
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, srcTexture);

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
        return true;
    }

    PacingDecision FrameGeneration::submitFrame(FrameInput const& input) {
        PacingDecision decision;
        if (!m_initialized || !m_config.enabled || input.colorTexture == 0 || input.width <= 0 || input.height <= 0) {
            return decision;
        }

        // Advance ping-pong slot
        int nextIndex = m_hasCurrFrame ? (1 - m_currIndex) : 0;

        // Reset temporal history if resolution changed
        if (m_hasCurrFrame
            && (m_frameHistory[m_currIndex].width != input.width
                || m_frameHistory[m_currIndex].height != input.height)) {
            m_hasPrevFrame = false;
            m_hasCurrFrame = false;
            nextIndex = 0;
        }

        if (!copyTextureToTarget(input.colorTexture, m_frameHistory[nextIndex], input.width, input.height)) {
            return decision;
        }

        if (m_hasCurrFrame) {
            m_hasPrevFrame = true;
        }
        m_currIndex = nextIndex;
        m_hasCurrFrame = true;
        m_lastDepthTexture = input.depthTexture;

        decision = m_framePacing.onRealFramePresented();

        if (!m_hasPrevFrame || !decision.shouldGenerate) {
            m_motionTexture = 0;
            return decision;
        }

        auto const& prevTarget = m_frameHistory[1 - m_currIndex];
        auto const& currTarget = m_frameHistory[m_currIndex];

        // 1. Bidirectional Optical Flow
        GLuint fwdFlow = m_opticalFlow.compute(
            prevTarget.texture,
            currTarget.texture,
            input.width,
            input.height,
            input.depthTexture
        );
        GLuint bwdFlow = m_opticalFlow.getBackwardFlowTarget().texture;

        // 2. Motion Estimation (fusing optical flow, optional engine motion vectors, and depth)
        if (fwdFlow != 0 && bwdFlow != 0) {
            auto const& flowTarget = m_opticalFlow.getForwardFlowTarget();
            m_motionTexture = m_motionEstimation.estimate(
                fwdFlow,
                bwdFlow,
                flowTarget.width,
                flowTarget.height,
                input.motionVectorTexture,
                input.depthTexture
            );
        } else {
            m_motionTexture = input.motionVectorTexture;
        }

        return decision;
    }

    GLuint FrameGeneration::generateIntermediateFrame(float t) {
        if (!m_initialized || !m_config.enabled || !m_hasPrevFrame || !m_hasCurrFrame) {
            return 0;
        }

        auto const& prevTarget = m_frameHistory[1 - m_currIndex];
        auto const& currTarget = m_frameHistory[m_currIndex];

        GLuint generated = m_frameInterpolation.interpolate(
            prevTarget.texture,
            currTarget.texture,
            m_motionTexture,
            currTarget.width,
            currTarget.height,
            t,
            m_lastDepthTexture
        );

        if (generated != 0) {
            m_lastGeneratedTexture = generated;
            m_framePacing.onGeneratedFramePresented();
        }
        return generated;
    }

    FrameGeneration& GetInstance() {
        static auto* s_instance = new FrameGeneration();
        return *s_instance;
    }

    bool Initialize(FrameGenerationConfig const& config) {
        return GetInstance().init(config);
    }

    void Shutdown() {
        GetInstance().shutdown();
    }

} // namespace XIME::Graphics::NGFG
