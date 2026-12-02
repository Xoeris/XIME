#pragma once

// The valid range of every setting, applied by all backends.
#include <XIME/Graphics/NGFG/Configs.hpp>
#include <XIME/Graphics/NGPER/Configs.hpp>

#include <algorithm>

namespace XIME::Graphics::NGFG {

    inline FrameInterpolationConfig sanitize(FrameInterpolationConfig c) {
        c.maxDisplacement = std::clamp(c.maxDisplacement, 4.0f, 64.0f);
        c.occlusionSensitivity = std::clamp(c.occlusionSensitivity, 0.0f, 1.0f);
        c.ghostingSuppression = std::clamp(c.ghostingSuppression, 0.0f, 1.0f);
        return c;
    }

} // namespace XIME::Graphics::NGFG

namespace XIME::Graphics::NGFG {

    inline MotionEstimationConfig sanitize(MotionEstimationConfig c) {
        c.engineVectorTrust = std::clamp(c.engineVectorTrust, 0.0f, 1.0f);
        c.spatialSmoothing = std::clamp(c.spatialSmoothing, 0.0f, 1.0f);
        c.depthSensitivity = std::clamp(c.depthSensitivity, 0.0f, 1.0f);
        c.maxDisplacement = std::clamp(c.maxDisplacement, 4.0f, 64.0f);
        return c;
    }

} // namespace XIME::Graphics::NGFG

namespace XIME::Graphics::NGFG {

    inline OpticalFlowConfig sanitize(OpticalFlowConfig c) {
        c.maxDisplacement = std::clamp(c.maxDisplacement, 4.0f, 64.0f);
        c.fieldScale = std::clamp(c.fieldScale, 0.25f, 1.0f);
        c.regularization = std::clamp(c.regularization, 0.001f, 0.5f);
        c.occlusionThreshold = std::clamp(c.occlusionThreshold, 0.05f, 1.0f);
        return c;
    }

} // namespace XIME::Graphics::NGFG

namespace XIME::Graphics::NGPER::Procedural {

    inline DetailSynthesisConfig sanitize(DetailSynthesisConfig c) {
        c.strength = std::clamp(c.strength, 0.0f, 1.0f);
        c.frequency = std::clamp(c.frequency, 0.5f, 4.0f);
        c.flatSuppression = std::clamp(c.flatSuppression, 0.0f, 0.5f);
        return c;
    }

} // namespace XIME::Graphics::NGPER::Procedural

namespace XIME::Graphics::NGPER::Procedural {

    inline GeometryReconstructionConfig sanitize(GeometryReconstructionConfig c) {
        c.contourStrength = std::clamp(c.contourStrength, 0.0f, 1.0f);
        c.curvatureWeight = std::clamp(c.curvatureWeight, 0.0f, 1.0f);
        return c;
    }

} // namespace XIME::Graphics::NGPER::Procedural

namespace XIME::Graphics::NGPER::Procedural {

    inline TextureReconstructionConfig sanitize(TextureReconstructionConfig c) {
        c.strength = std::clamp(c.strength, 0.0f, 1.0f);
        c.anisotropy = std::clamp(c.anisotropy, 0.0f, 1.0f);
        return c;
    }

} // namespace XIME::Graphics::NGPER::Procedural

namespace XIME::Graphics::NGPER::Resolution {

    inline DownsamplingConfig sanitize(DownsamplingConfig c) {
        c.scale = std::clamp(c.scale, 0.25f, 1.0f);
        return c;
    }

} // namespace XIME::Graphics::NGPER::Resolution

namespace XIME::Graphics::NGPER::Resolution {

    inline ReconstructionConfig sanitize(ReconstructionConfig c) {
        c.detailRecovery = std::clamp(c.detailRecovery, 0.0f, 1.0f);
        c.edgePreservation = std::clamp(c.edgePreservation, 0.0f, 1.0f);
        return c;
    }

} // namespace XIME::Graphics::NGPER::Resolution

namespace XIME::Graphics::NGPER::Resolution {

    inline UpscalingConfig sanitize(UpscalingConfig c) {
        c.edgeAdaptiveStrength = std::clamp(c.edgeAdaptiveStrength, 0.0f, 1.0f);
        c.antiRinging = std::clamp(c.antiRinging, 0.0f, 1.0f);
        return c;
    }

} // namespace XIME::Graphics::NGPER::Resolution

namespace XIME::Graphics::NGPER::Spatial {

    inline EdgeReconstructionConfig sanitize(EdgeReconstructionConfig c) {
        c.edgeThreshold = std::clamp(c.edgeThreshold, 0.01f, 0.5f);
        c.spanMax = std::clamp(c.spanMax, 1.0f, 8.0f);
        c.subpixelBlend = std::clamp(c.subpixelBlend, 0.0f, 1.0f);
        return c;
    }

} // namespace XIME::Graphics::NGPER::Spatial

namespace XIME::Graphics::NGPER::Spatial {

    inline ImageEnhancementConfig sanitize(ImageEnhancementConfig c) {
        c.sharpness = std::clamp(c.sharpness, 0.0f, 1.0f);
        c.localContrast = std::clamp(c.localContrast, 0.0f, 1.0f);
        c.vibrancy = std::clamp(c.vibrancy, 0.0f, 2.0f);
        c.exposure = std::clamp(c.exposure, 0.5f, 2.0f);
        return c;
    }

} // namespace XIME::Graphics::NGPER::Spatial

namespace XIME::Graphics::NGPER::Temporal {

    inline FrameAccumulationConfig sanitize(FrameAccumulationConfig c) {
        c.historyWeight = std::clamp(c.historyWeight, 0.0f, 0.95f);
        c.varianceGamma = std::clamp(c.varianceGamma, 0.25f, 3.0f);
        c.maxDisplacement = std::clamp(c.maxDisplacement, 1.0f, 64.0f);
        return c;
    }

} // namespace XIME::Graphics::NGPER::Temporal

namespace XIME::Graphics::NGPER::Temporal {

    inline MotionEstimationConfig sanitize(MotionEstimationConfig c) {
        c.maxDisplacement = std::clamp(c.maxDisplacement, 1.0f, 64.0f);
        c.fieldScale = std::clamp(c.fieldScale, 0.25f, 1.0f);
        c.regularization = std::clamp(c.regularization, 0.001f, 0.5f);
        return c;
    }

} // namespace XIME::Graphics::NGPER::Temporal
