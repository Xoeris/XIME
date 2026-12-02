#pragma once

// Settings shared by every backend.
#include <XIME/Graphics/NGPER/Quality.hpp>

namespace XIME::Graphics::NGPER::Procedural {

    struct DetailSynthesisConfig {
        /// Intensity of synthesized procedural micro-detail (0.0..1.0).
        float strength = 0.25f;
        /// Spatial frequency scale for procedural detail octaves (0.5..4.0).
        float frequency = 1.5f;
        /// Gradient threshold below which flat surfaces remain untouched (0.0..0.5).
        float flatSuppression = 0.08f;
    };

} // namespace XIME::Graphics::NGPER::Procedural

namespace XIME::Graphics::NGPER::Procedural {

    struct GeometryReconstructionConfig {
        /// Silhouette / geometric contour sharpening strength (0.0..1.0).
        float contourStrength = 0.6f;
        /// Curvature preservation factor for crisp geometric shapes (0.0..1.0).
        float curvatureWeight = 0.75f;
    };

} // namespace XIME::Graphics::NGPER::Procedural

namespace XIME::Graphics::NGPER::Procedural {

    struct TextureReconstructionConfig {
        /// Anisotropic structure-tensor deblurring / reconstruction strength (0.0..1.0).
        float strength = 0.45f;
        /// Directional coherence bias along dominant texture orientation (0.0..1.0).
        float anisotropy = 0.7f;
    };

} // namespace XIME::Graphics::NGPER::Procedural

namespace XIME::Graphics::NGPER::Resolution {

    struct DownsamplingConfig {
        /// Target scale factor (0.25..1.0).
        float scale = 0.75f;
        /// Anti-flicker Karis luma weighting to suppress specular aliasing.
        bool karisAverage = true;
    };

} // namespace XIME::Graphics::NGPER::Resolution

namespace XIME::Graphics::NGPER::Resolution {

    struct ReconstructionConfig {
        /// High-frequency sub-pixel detail recovery strength (0.0..1.0).
        float detailRecovery = 0.5f;
        /// Edge preservation weight during reconstruction (0.0..1.0).
        float edgePreservation = 0.8f;
    };

} // namespace XIME::Graphics::NGPER::Resolution

namespace XIME::Graphics::NGPER::Resolution {

    struct UpscalingConfig {
        /// Directional edge-adaptive sharpness / Lanczos lobe strength (0.0..1.0).
        float edgeAdaptiveStrength = 0.85f;
        /// Ringing clamp factor to prevent overshoot halos around high-contrast edges.
        float antiRinging = 0.9f;
    };

} // namespace XIME::Graphics::NGPER::Resolution

namespace XIME::Graphics::NGPER::Spatial {

    struct EdgeReconstructionConfig {
        /// Edge detection contrast threshold (0.02..0.25).
        float edgeThreshold = 0.0625f;
        /// Maximum directional edge smoothing span in pixels (1.0..8.0).
        float spanMax = 6.0f;
        /// Sub-pixel anti-aliasing blend factor (0.0..1.0).
        float subpixelBlend = 0.75f;
    };

} // namespace XIME::Graphics::NGPER::Spatial

namespace XIME::Graphics::NGPER::Spatial {

    struct ImageEnhancementConfig {
        /// RCAS-inspired contrast-adaptive sharpening strength (0.0..1.0).
        float sharpness = 0.5f;
        /// Local micro-contrast boost (0.0..1.0).
        float localContrast = 0.15f;
        /// Color vibrancy / saturation multiplier (0.0..2.0, 1.0 = neutral).
        float vibrancy = 1.08f;
        /// Exposure / brightness multiplier (0.5..2.0, 1.0 = neutral).
        float exposure = 1.0f;
    };

} // namespace XIME::Graphics::NGPER::Spatial

namespace XIME::Graphics::NGPER::Temporal {

    struct FrameAccumulationConfig {
        /// Maximum historical weight for static pixels (0.0..0.95).
        float historyWeight = 0.85f;
        /// Neighborhood variance clamp tightness (0.5..2.0, lower = less ghosting).
        float varianceGamma = 1.0f;
        /// Max displacement matching MotionEstimationConfig::maxDisplacement.
        float maxDisplacement = 16.0f;
    };

} // namespace XIME::Graphics::NGPER::Temporal

namespace XIME::Graphics::NGPER::Temporal {

    struct MotionEstimationConfig {
        /// Maximum optical flow search displacement in pixels (4.0..32.0).
        float maxDisplacement = 16.0f;
        /// Resolution scale for the motion vector field (0.25..1.0).
        float fieldScale = 0.5f;
        /// Gradient regularization lambda to stabilize flat regions.
        float regularization = 0.02f;
    };

} // namespace XIME::Graphics::NGPER::Temporal

namespace XIME::Graphics::NGPER::Core {

    struct PipelineConfig {
        // Stage toggles
        bool enableDownsampling = false;
        bool enableUpscaling = true;
        bool enableResolutionReconstruction = true;
        bool enableTemporal = true;
        bool enableEdgeReconstruction = true;
        bool enableTextureReconstruction = true;
        bool enableGeometryReconstruction = true;
        bool enableDetailSynthesis = true;
        bool enableImageEnhancement = true;

        // Per-stage configurations
        Resolution::DownsamplingConfig downsampling;
        Resolution::UpscalingConfig upscaling;
        Resolution::ReconstructionConfig resolutionReconstruction;
        Temporal::MotionEstimationConfig motionEstimation;
        Temporal::FrameAccumulationConfig frameAccumulation;
        Spatial::EdgeReconstructionConfig edgeReconstruction;
        Procedural::TextureReconstructionConfig textureReconstruction;
        Procedural::GeometryReconstructionConfig geometryReconstruction;
        Procedural::DetailSynthesisConfig detailSynthesis;
        Spatial::ImageEnhancementConfig imageEnhancement;

        /// Build a balanced configuration tuned for the given QualityPreset.
        static PipelineConfig fromPreset(Runtime::QualityPreset preset);

        /// Auto-detect hardware via Runtime::HardwareDetection and return an optimal config.
        static PipelineConfig autoDetect();
    };

} // namespace XIME::Graphics::NGPER::Core
