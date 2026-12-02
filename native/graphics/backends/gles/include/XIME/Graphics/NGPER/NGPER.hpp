#pragma once

/**
 * XIME.Graphics.NGPER — Umbrella Header
 *
 * Includes all NGPER subsystems:
 *   - Core
 *   - Resolution (Upscaling, Reconstruction, Downsampling)
 *   - Procedural (DetailSynthesis, TextureReconstruction, GeometryReconstruction)
 *   - Temporal (MotionEstimation, FrameAccumulation)
 *   - Spatial (EdgeReconstruction, ImageEnhancement)
 *   - Runtime (GPUAcceleration, HardwareDetection)
 */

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

#include <XIME/Graphics/NGPER/Core/Core.hpp>

namespace XIME::Graphics::NGPER {

    /// Initialize the default global NGPER Resolution Enhancement pipeline.
    XIME_DLL bool Initialize(Core::PipelineConfig const& config = Core::PipelineConfig::autoDetect());

    /// Shut down the default global NGPER pipeline.
    XIME_DLL void Shutdown();

    /// Access the default global NGPER Pipeline instance.
    XIME_DLL Core::Pipeline& GetInstance();

} // namespace XIME::Graphics::NGPER
