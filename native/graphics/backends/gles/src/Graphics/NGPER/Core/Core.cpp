#include <XIME/Graphics/NGPER/NGPER.hpp>

using namespace XIME::Graphics::RHI::GLES;

namespace XIME::Graphics::NGPER::Core {

    PipelineConfig PipelineConfig::autoDetect() {
        auto const& hw = Runtime::HardwareDetection::getCached();
        return fromPreset(hw.recommendedPreset);
    }

    Pipeline::~Pipeline() {
        shutdown();
    }

    bool Pipeline::init(PipelineConfig const& config) {
        shutdown();
        m_hardwareInfo = Runtime::HardwareDetection::detect();
        m_config = config;

        bool ok = m_downsampling.init(m_config.downsampling)
            && m_upscaling.init(m_config.upscaling)
            && m_resolutionReconstruction.init(m_config.resolutionReconstruction)
            && m_motionEstimation.init(m_config.motionEstimation)
            && m_frameAccumulation.init(m_config.frameAccumulation)
            && m_edgeReconstruction.init(m_config.edgeReconstruction)
            && m_textureReconstruction.init(m_config.textureReconstruction)
            && m_geometryReconstruction.init(m_config.geometryReconstruction)
            && m_detailSynthesis.init(m_config.detailSynthesis)
            && m_imageEnhancement.init(m_config.imageEnhancement);

        if (!ok) {
            logError("[XIME.Graphics.NGPER] Failed to initialize one or more pipeline stages");
            shutdown();
            return false;
        }

        logInfo(
            "[XIME.Graphics.NGPER] Initialized on '{}' ({} {}, tier={}, preset={})",
            m_hardwareInfo.renderer,
            m_hardwareInfo.isGLES ? "OpenGL ES" : "OpenGL",
            m_hardwareInfo.glVersion,
            Runtime::HardwareDetection::tierToString(m_hardwareInfo.tier),
            Runtime::HardwareDetection::presetToString(m_hardwareInfo.recommendedPreset)
        );

        m_initialized = true;
        return true;
    }

    void Pipeline::shutdown() {
        destroyCaptureTexture();

        m_downsampling.shutdown();
        m_upscaling.shutdown();
        m_resolutionReconstruction.shutdown();
        m_motionEstimation.shutdown();
        m_frameAccumulation.shutdown();
        m_edgeReconstruction.shutdown();
        m_textureReconstruction.shutdown();
        m_geometryReconstruction.shutdown();
        m_detailSynthesis.shutdown();
        m_imageEnhancement.shutdown();

        m_outputTexture = 0;
        m_outputWidth = 0;
        m_outputHeight = 0;
        m_initialized = false;
    }

    void Pipeline::setConfig(PipelineConfig const& config) {
        m_config = config;
        m_downsampling.setConfig(m_config.downsampling);
        m_upscaling.setConfig(m_config.upscaling);
        m_resolutionReconstruction.setConfig(m_config.resolutionReconstruction);
        m_motionEstimation.setConfig(m_config.motionEstimation);
        m_frameAccumulation.setConfig(m_config.frameAccumulation);
        m_edgeReconstruction.setConfig(m_config.edgeReconstruction);
        m_textureReconstruction.setConfig(m_config.textureReconstruction);
        m_geometryReconstruction.setConfig(m_config.geometryReconstruction);
        m_detailSynthesis.setConfig(m_config.detailSynthesis);
        m_imageEnhancement.setConfig(m_config.imageEnhancement);
    }

    void Pipeline::resetTemporalHistory() {
        m_frameAccumulation.resetHistory();
    }

    bool Pipeline::ensureCaptureTexture(int width, int height) {
        if (width <= 0 || height <= 0) return false;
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

    void Pipeline::destroyCaptureTexture() {
        if (m_captureTexture != 0) {
            glDeleteTextures(1, &m_captureTexture);
            m_captureTexture = 0;
        }
        m_captureWidth = 0;
        m_captureHeight = 0;
    }

    GLuint Pipeline::process(
        GLuint sourceTexture,
        int sourceWidth,
        int sourceHeight,
        int targetWidth,
        int targetHeight
    ) {
        if (!m_initialized || sourceTexture == 0 || sourceWidth <= 0 || sourceHeight <= 0) {
            return 0;
        }

        int finalW = targetWidth > 0 ? targetWidth : sourceWidth;
        int finalH = targetHeight > 0 ? targetHeight : sourceHeight;

        GLuint currentTex = sourceTexture;
        int currentW = sourceWidth;
        int currentH = sourceHeight;

        // 1. Resolution::Downsampling
        if (m_config.enableDownsampling && m_config.downsampling.scale < 0.999f) {
            GLuint downTex = m_downsampling.process(currentTex, currentW, currentH);
            if (downTex != 0) {
                currentTex = downTex;
                currentW = m_downsampling.getOutputTarget().width;
                currentH = m_downsampling.getOutputTarget().height;
            }
        }

        // 2. Resolution::Upscaling
        if (m_config.enableUpscaling && (currentW != finalW || currentH != finalH)) {
            GLuint upTex = m_upscaling.process(currentTex, currentW, currentH, finalW, finalH);
            if (upTex != 0) {
                currentTex = upTex;
                currentW = finalW;
                currentH = finalH;
            }
        }

        // 3. Resolution::Reconstruction
        if (m_config.enableResolutionReconstruction) {
            GLuint recTex = m_resolutionReconstruction.process(currentTex, currentW, currentH);
            if (recTex != 0) {
                currentTex = recTex;
            }
        }

        // 4. Temporal (MotionEstimation -> FrameAccumulation)
        if (m_config.enableTemporal) {
            GLuint prevTex = m_frameAccumulation.getPreviousFrameTexture();
            GLuint motionTex = 0;
            if (prevTex != 0) {
                motionTex = m_motionEstimation.process(currentTex, prevTex, currentW, currentH);
            }
            GLuint accTex = m_frameAccumulation.process(currentTex, motionTex, currentW, currentH);
            if (accTex != 0) {
                currentTex = accTex;
            }
        }

        // 5. Spatial::EdgeReconstruction
        if (m_config.enableEdgeReconstruction) {
            GLuint edgeTex = m_edgeReconstruction.process(currentTex, currentW, currentH);
            if (edgeTex != 0) {
                currentTex = edgeTex;
            }
        }

        // 6. Procedural::TextureReconstruction
        if (m_config.enableTextureReconstruction) {
            GLuint texRec = m_textureReconstruction.process(currentTex, currentW, currentH);
            if (texRec != 0) {
                currentTex = texRec;
            }
        }

        // 7. Procedural::GeometryReconstruction
        if (m_config.enableGeometryReconstruction) {
            GLuint geoRec = m_geometryReconstruction.process(currentTex, currentW, currentH);
            if (geoRec != 0) {
                currentTex = geoRec;
            }
        }

        // 8. Procedural::DetailSynthesis
        if (m_config.enableDetailSynthesis) {
            GLuint detailTex = m_detailSynthesis.process(currentTex, currentW, currentH);
            if (detailTex != 0) {
                currentTex = detailTex;
            }
        }

        // 9. Spatial::ImageEnhancement
        if (m_config.enableImageEnhancement) {
            GLuint enhTex = m_imageEnhancement.process(currentTex, currentW, currentH);
            if (enhTex != 0) {
                currentTex = enhTex;
            }
        }

        m_outputTexture = currentTex;
        m_outputWidth = currentW;
        m_outputHeight = currentH;
        return m_outputTexture;
    }

    void Pipeline::processFramebuffer() {
        if (!m_initialized) return;

        GLint viewport[4] = {0, 0, 0, 0};
        glGetIntegerv(GL_VIEWPORT, viewport);
        if (viewport[2] <= 0 || viewport[3] <= 0) return;

        {
            Runtime::GLStateScope captureGuard;
            Runtime::GPUAcceleration::bindTextureUnit(0, 0);
            if (!ensureCaptureTexture(viewport[2], viewport[3])) {
                return;
            }
            glBindTexture(GL_TEXTURE_2D, m_captureTexture);
            glCopyTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, viewport[0], viewport[1], viewport[2], viewport[3]);
        }

        GLuint result = process(m_captureTexture, viewport[2], viewport[3], viewport[2], viewport[3]);
        if (result != 0) {
            Runtime::GPUAcceleration::blitToCurrentFramebuffer(
                result,
                viewport[0],
                viewport[1],
                viewport[2],
                viewport[3]
            );
        }
    }

} // namespace XIME::Graphics::NGPER::Core

namespace XIME::Graphics::NGPER {

    Core::Pipeline& GetInstance() {
        static auto* s_instance = new Core::Pipeline();
        return *s_instance;
    }

    bool Initialize(Core::PipelineConfig const& config) {
        return GetInstance().init(config);
    }

    void Shutdown() {
        GetInstance().shutdown();
    }

} // namespace XIME::Graphics::NGPER
