#include <XIME/Graphics/NGPER/Configs.hpp>

namespace XIME::Graphics::NGPER::Core {

    PipelineConfig PipelineConfig::fromPreset(Runtime::QualityPreset preset) {
        PipelineConfig cfg;
        switch (preset) {
            case Runtime::QualityPreset::Performance:
                cfg.enableDownsampling = true;
                cfg.downsampling.scale = 0.75f;
                cfg.enableUpscaling = true;
                cfg.enableResolutionReconstruction = false;
                cfg.enableTemporal = false;
                cfg.enableEdgeReconstruction = true;
                cfg.enableTextureReconstruction = false;
                cfg.enableGeometryReconstruction = false;
                cfg.enableDetailSynthesis = false;
                cfg.enableImageEnhancement = true;
                cfg.imageEnhancement.sharpness = 0.55f;
                break;

            case Runtime::QualityPreset::Balanced:
                cfg.enableDownsampling = false;
                cfg.enableUpscaling = true;
                cfg.enableResolutionReconstruction = true;
                cfg.enableTemporal = true;
                cfg.motionEstimation.fieldScale = 0.5f;
                cfg.enableEdgeReconstruction = true;
                cfg.enableTextureReconstruction = true;
                cfg.enableGeometryReconstruction = false;
                cfg.enableDetailSynthesis = false;
                cfg.enableImageEnhancement = true;
                break;

            case Runtime::QualityPreset::Quality:
                cfg.enableDownsampling = false;
                cfg.enableUpscaling = true;
                cfg.enableResolutionReconstruction = true;
                cfg.enableTemporal = true;
                cfg.motionEstimation.fieldScale = 0.5f;
                cfg.enableEdgeReconstruction = true;
                cfg.enableTextureReconstruction = true;
                cfg.enableGeometryReconstruction = true;
                cfg.enableDetailSynthesis = true;
                cfg.detailSynthesis.strength = 0.2f;
                cfg.enableImageEnhancement = true;
                break;

            case Runtime::QualityPreset::Ultra:
                cfg.enableDownsampling = false;
                cfg.enableUpscaling = true;
                cfg.enableResolutionReconstruction = true;
                cfg.enableTemporal = true;
                cfg.motionEstimation.fieldScale = 0.75f;
                cfg.enableEdgeReconstruction = true;
                cfg.enableTextureReconstruction = true;
                cfg.enableGeometryReconstruction = true;
                cfg.enableDetailSynthesis = true;
                cfg.detailSynthesis.strength = 0.3f;
                cfg.enableImageEnhancement = true;
                cfg.imageEnhancement.sharpness = 0.6f;
                break;
        }
        return cfg;
    }

} // namespace XIME::Graphics::NGPER::Core
