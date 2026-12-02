#pragma once

// Settings shared by every backend.
#include <XIME/Graphics/NGFG/FramePacing.hpp>

namespace XIME::Graphics::NGFG {

    struct FrameInterpolationConfig {
        /// Max pixel displacement matching OpticalFlow / MotionEstimation.
        float maxDisplacement = 24.0f;
        /// Disocclusion fallback threshold below which low-confidence pixels blend conservatively.
        float occlusionSensitivity = 0.65f;
        /// Ghosting suppression strength on high color-difference warps (0.0..1.0).
        float ghostingSuppression = 0.75f;
    };

} // namespace XIME::Graphics::NGFG

namespace XIME::Graphics::NGFG {

    struct MotionEstimationConfig {
        /// Weight favoring game-supplied motion vectors over optical flow when both exist (0.0..1.0).
        float engineVectorTrust = 0.75f;
        /// Spatial median/smoothing strength to remove outlier motion spikes (0.0..1.0).
        float spatialSmoothing = 0.45f;
        /// Depth discontinuity sensitivity for foreground/background separation (0.0..1.0).
        float depthSensitivity = 0.6f;
        /// Max pixel displacement matching OpticalFlowConfig::maxDisplacement.
        float maxDisplacement = 24.0f;
    };

} // namespace XIME::Graphics::NGFG

namespace XIME::Graphics::NGFG {

    struct OpticalFlowConfig {
        /// Maximum pixel displacement represented in the flow field (4.0..64.0).
        float maxDisplacement = 24.0f;
        /// Flow field resolution scale relative to input frames (0.25..1.0).
        float fieldScale = 0.5f;
        /// Regularization constant for flat/low-gradient areas.
        float regularization = 0.015f;
        /// Forward-backward consistency threshold for occlusion masking (0.05..1.0).
        float occlusionThreshold = 0.25f;
    };

} // namespace XIME::Graphics::NGFG

namespace XIME::Graphics::NGFG {

    struct FrameGenerationConfig {
        bool enabled = true;
        OpticalFlowConfig opticalFlow;
        MotionEstimationConfig motionEstimation;
        FrameInterpolationConfig frameInterpolation;
        FramePacingConfig framePacing;
    };

} // namespace XIME::Graphics::NGFG
