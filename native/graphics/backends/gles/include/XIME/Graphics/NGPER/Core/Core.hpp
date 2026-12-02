#pragma once

#include <XIME/Export.hpp>
#include <XIME/Graphics/NGPER/Configs.hpp>
#include <XIME/Graphics/NGPER/Runtime/HardwareDetection.hpp>
#include <XIME/Graphics/NGPER/Runtime/GPUAcceleration.hpp>
#include <XIME/Graphics/NGPER/Resolution/Downsampling.hpp>
#include <XIME/Graphics/NGPER/Resolution/Upscaling.hpp>
#include <XIME/Graphics/NGPER/Resolution/Reconstruction.hpp>
#include <XIME/Graphics/NGPER/Spatial/EdgeReconstruction.hpp>
#include <XIME/Graphics/NGPER/Spatial/ImageEnhancement.hpp>
#include <XIME/Graphics/NGPER/Temporal/MotionEstimation.hpp>
#include <XIME/Graphics/NGPER/Temporal/FrameAccumulation.hpp>
#include <XIME/Graphics/NGPER/Procedural/DetailSynthesis.hpp>
#include <XIME/Graphics/NGPER/Procedural/TextureReconstruction.hpp>
#include <XIME/Graphics/NGPER/Procedural/GeometryReconstruction.hpp>

namespace XIME::Graphics::NGPER::Core {

    /**
     * XIME.Graphics.NGPER.Core.Pipeline
     *
     * Main orchestrator for the NGPER graphics pipeline, chaining:
     *   Resolution (Downsampling -> Upscaling -> Reconstruction)
     *   -> Temporal (MotionEstimation -> FrameAccumulation)
     *   -> Spatial (EdgeReconstruction)
     *   -> Procedural (TextureReconstruction -> GeometryReconstruction -> DetailSynthesis)
     *   -> Spatial (ImageEnhancement)
     */
    class XIME_DLL Pipeline {
    public:
        Pipeline() = default;
        ~Pipeline();

        Pipeline(Pipeline const&) = delete;
        Pipeline& operator=(Pipeline const&) = delete;

        bool init(PipelineConfig const& config = PipelineConfig::autoDetect());
        void shutdown();
        bool isInitialized() const noexcept { return m_initialized; }

        void setConfig(PipelineConfig const& config);
        PipelineConfig const& getConfig() const noexcept { return m_config; }

        /// Reset temporal history buffers (call on scene switches).
        void resetTemporalHistory();

        /// Process an input texture through all enabled NGPER passes and return the output GL texture.
        GLuint process(
            GLuint sourceTexture,
            int sourceWidth,
            int sourceHeight,
            int targetWidth = 0,
            int targetHeight = 0
        );

        /// Capture the current framebuffer viewport, process through NGPER, and blit back.
        void processFramebuffer();

        GLuint getOutputTexture() const noexcept { return m_outputTexture; }
        int getOutputWidth() const noexcept { return m_outputWidth; }
        int getOutputHeight() const noexcept { return m_outputHeight; }

        Runtime::HardwareInfo const& getHardwareInfo() const noexcept { return m_hardwareInfo; }

    private:
        bool ensureCaptureTexture(int width, int height);
        void destroyCaptureTexture();

        PipelineConfig m_config;
        Runtime::HardwareInfo m_hardwareInfo;
        bool m_initialized = false;

        Resolution::Downsampling m_downsampling;
        Resolution::Upscaling m_upscaling;
        Resolution::Reconstruction m_resolutionReconstruction;
        Temporal::MotionEstimation m_motionEstimation;
        Temporal::FrameAccumulation m_frameAccumulation;
        Spatial::EdgeReconstruction m_edgeReconstruction;
        Procedural::TextureReconstruction m_textureReconstruction;
        Procedural::GeometryReconstruction m_geometryReconstruction;
        Procedural::DetailSynthesis m_detailSynthesis;
        Spatial::ImageEnhancement m_imageEnhancement;

        GLuint m_captureTexture = 0;
        int m_captureWidth = 0;
        int m_captureHeight = 0;

        GLuint m_outputTexture = 0;
        int m_outputWidth = 0;
        int m_outputHeight = 0;
    };

} // namespace XIME::Graphics::NGPER::Core
