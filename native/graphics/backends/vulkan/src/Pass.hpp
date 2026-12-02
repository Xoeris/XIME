#pragma once

// A pipeline together with the image it renders into, resized on demand.
#include "VulkanDevice.hpp"

namespace XIME::Graphics::RHI::Vulkan {

    class Target {
    public:
        explicit Target(VulkanDevice& device) : m_device(device) {}
        ~Target() { m_device.destroyTarget(m_image); }
        Target(Target const&) = delete;
        Target& operator=(Target const&) = delete;

        bool resize(int width, int height) {
            if (m_image && m_image.width == width && m_image.height == height) return true;
            m_device.destroyTarget(m_image);
            m_image = m_device.createTarget(width, height);
            return static_cast<bool>(m_image);
        }
        Image image() const noexcept { return m_image; }

    private:
        VulkanDevice& m_device;
        Image m_image;
    };

    class Shader {
    public:
        explicit Shader(VulkanDevice& device) : m_device(device) {}
        ~Shader() { m_device.destroyPipeline(m_pipeline); }
        Shader(Shader const&) = delete;
        Shader& operator=(Shader const&) = delete;

        bool init(std::span<std::uint32_t const> spirv, std::uint32_t pushSize) {
            return m_device.createPipeline(spirv, pushSize, false, m_pipeline);
        }

        // Inputs in sampler declaration order; an invalid Image marks one the shader is told to ignore.
        template <class Push>
        bool draw(std::initializer_list<Image> inputs, Image target, Push const& push) {
            return m_device.draw(m_pipeline, {inputs.begin(), inputs.size()}, target, &push);
        }
        bool copy(Image source, Image target) { return m_device.draw(m_pipeline, {&source, 1}, target, nullptr); }

    private:
        VulkanDevice& m_device;
        Pipeline m_pipeline;
    };

} // namespace XIME::Graphics::RHI::Vulkan
