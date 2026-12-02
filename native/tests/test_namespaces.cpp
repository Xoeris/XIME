// The names that moved still name the same things (Migration-Compatibility.md). Compiling is the test.
#include <XIME/Blur/StackBlur.hpp>
#include <XIME/Graphics/Backends/GLES.hpp>
#include <XIME/Graphics/Device.hpp>
#include <XIME/Graphics/GL.hpp>
#include <XIME/Shader/Blur/Glass.hpp>
#include <XIME/Shader/Blur/GlassEffect.hpp>
#ifdef XIME_TEST_VULKAN_NAMES
#  include <XIME/Graphics/Backends/Vulkan.hpp>
#endif

#include <type_traits>

namespace G = XIME::Graphics;
static_assert(std::is_same_v<G::Device, G::RHI::Device>);
static_assert(std::is_same_v<G::Capabilities, G::RHI::Capabilities>);
static_assert(std::is_same_v<G::Backend, G::RHI::Backend>);
static_assert(std::is_same_v<G::Image, G::Resources::Image>);
static_assert(std::is_same_v<G::GL::Program, G::RHI::GLES::Program>);
static_assert(std::is_same_v<XIME::Shader::Blur::Glass, G::Blur::Glass>);
static_assert(std::is_same_v<XIME::Shader::Blur::GlassEffect, G::Blur::GlassEffect>);
static_assert(std::is_same_v<XIME::Shader::Blur::GlassConfig, G::Blur::GlassConfig>);
static_assert(std::is_same_v<decltype(&XIME::Blur::stackBlur), decltype(&G::Blur::stackBlur)>);
#ifdef XIME_TEST_VULKAN_NAMES
static_assert(std::is_same_v<G::Vulkan::HostDevice, G::RHI::Vulkan::HostDevice>);
#endif

int main() {
    auto const before = &G::GLES::importTexture;
    return before == &G::RHI::GLES::importTexture ? 0 : 1;
}
