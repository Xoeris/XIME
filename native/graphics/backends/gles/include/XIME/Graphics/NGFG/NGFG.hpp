#pragma once

/**
 * XIME.Graphics.NGFG — Next-Graphics Frame Generation
 *
 * Independent frame generation technology in the XIME.Graphics ecosystem:
 *   - OpticalFlow
 *   - MotionEstimation
 *   - FrameInterpolation
 *   - FramePacing
 *   - FrameGeneration
 */

#include <XIME/Export.hpp>
#include <XIME/Graphics/NGFG/OpticalFlow.hpp>
#include <XIME/Graphics/NGFG/MotionEstimation.hpp>
#include <XIME/Graphics/NGFG/FrameInterpolation.hpp>
#include <XIME/Graphics/NGFG/FramePacing.hpp>
#include <XIME/Graphics/NGFG/FrameGeneration.hpp>

namespace XIME::Graphics::NGFG {

    /// Initialize the default global NGFG FrameGeneration runtime.
    XIME_DLL bool Initialize(FrameGenerationConfig const& config = {});

    /// Shut down the default global NGFG runtime.
    XIME_DLL void Shutdown();

    /// Access the default global NGFG FrameGeneration instance.
    XIME_DLL FrameGeneration& GetInstance();

} // namespace XIME::Graphics::NGFG
