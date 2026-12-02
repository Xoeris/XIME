#pragma once

// The factories each compiled backend provides; the public factories dispatch to them.
#include <XIME/Graphics/Device.hpp>
#include <XIME/Graphics/NGFG/FrameGenerator.hpp>
#include <XIME/Graphics/NGPER/Upscaler.hpp>
#include <XIME/Shader/Blur/GlassEffect.hpp>

namespace XIME::Graphics::RHI::Detail {

    std::unique_ptr<Device> createGlesDevice(std::string* error);
    std::unique_ptr<Device> createVulkanDevice(std::string* error);

    std::unique_ptr<XIME::Graphics::Blur::GlassEffect> createGlesGlass(Device&, XIME::Graphics::Blur::GlassConfig const&);
    std::unique_ptr<XIME::Graphics::Blur::GlassEffect> createVulkanGlass(Device&, XIME::Graphics::Blur::GlassConfig const&);

    std::unique_ptr<NGPER::Upscaler> createGlesUpscaler(Device&, std::optional<NGPER::Runtime::QualityPreset>);
    std::unique_ptr<NGPER::Upscaler> createVulkanUpscaler(Device&, std::optional<NGPER::Runtime::QualityPreset>);

    std::unique_ptr<NGFG::FrameGenerator> createGlesFrameGenerator(Device&, NGFG::FramePacingConfig const&);
    std::unique_ptr<NGFG::FrameGenerator> createVulkanFrameGenerator(Device&, NGFG::FramePacingConfig const&);

} // namespace XIME::Graphics::RHI::Detail
