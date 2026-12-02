#pragma once

#include <XIME/Graphics/Backends/Vulkan.hpp>

#include <map>

namespace XIME::Graphics::RHI::Vulkan {

    // A draw that samples up to kMaxInputs images and writes another with a fullscreen triangle.
    inline constexpr std::uint32_t kMaxInputs = 4;

    struct Pipeline {
        VkPipeline handle = VK_NULL_HANDLE;
        std::uint32_t pushSize = 0;
    };

    /**
     * Images stay in VK_IMAGE_LAYOUT_GENERAL. Draws are recorded into one command buffer that flush() submits without
     * waiting; a few buffers rotate, so recording blocks only when the GPU is that far behind. Creating, reading and
     * destroying resources waits for everything submitted.
     */
    class VulkanDevice final : public Device {
    public:
        VulkanDevice() = default;
        ~VulkanDevice() override;
        bool init(std::string& error);                           // own instance and device
        bool adopt(HostDevice const& host, std::string& error); // the host's

        Capabilities const& capabilities() const noexcept override { return m_capabilities; }
        Image createImage(int width, int height, std::span<std::uint8_t const> pixels) override;
        void destroyImage(Image image) override;
        bool readImage(Image image, std::span<std::uint8_t> out) override;

        // For effects.
        Image createTarget(int width, int height) { return makeImage(width, height, {}, Kind::Target); }
        void destroyTarget(Image image);
        bool createPipeline(std::span<std::uint32_t const> fragment, std::uint32_t pushSize, bool blend, Pipeline& out);
        void destroyPipeline(Pipeline& pipeline);
        /// Whether the handle names a live image of that size.
        bool holds(Image image) const { return find(image) != nullptr; }
        /// Inputs follow the shader's sampler order. An invalid Image binds the first one instead.
        bool draw(Pipeline const& pipeline, std::span<Image const> inputs, Image target, void const* push);
        /// Submits what was recorded, if anything. Effects call it at the end of each public call.
        bool flush();

        Image importImage(VkImage image, VkImageView view, int width, int height);
        NativeImage nativeImage(Image image) const;

    private:
        enum class Kind {
            Created, // by createImage: destroyImage may free it
            Target,  // an effect's own
            Imported // the host owns image and view
        };
        struct Frame {
            VkCommandBuffer commands = VK_NULL_HANDLE;
            VkFence fence = VK_NULL_HANDLE;
            VkDescriptorPool descriptors = VK_NULL_HANDLE;
            std::uint32_t sets = 0;
            bool recording = false;
            bool pending = false; // submitted, fence not yet waited for
        };
        struct Texture {
            VkImage image = VK_NULL_HANDLE;
            VkDeviceMemory memory = VK_NULL_HANDLE;
            VkImageView view = VK_NULL_HANDLE;
            VkFramebuffer framebuffer = VK_NULL_HANDLE;
            int width = 0, height = 0;
            Kind kind = Kind::Created;
        };
        struct Buffer {
            VkBuffer buffer = VK_NULL_HANDLE;
            VkDeviceMemory memory = VK_NULL_HANDLE;
        };

        Image makeImage(int width, int height, std::span<std::uint8_t const> pixels, Kind kind);
        bool describe(VkPhysicalDeviceProperties const& properties);
        bool ensureFramebuffer(Texture& texture);
        VkCommandBuffer record(); // the current command buffer, begun; null on failure
        bool wait(Frame& frame);
        bool finish();            // flush and wait for everything
        Texture const* find(Image image) const;
        Texture* find(Image image);
        void erase(std::uint64_t handle);
        void release(Texture& texture);
        bool allocate(VkMemoryRequirements const& needs, VkMemoryPropertyFlags flags, VkDeviceMemory& out);
        bool createStaging(VkDeviceSize size, VkBufferUsageFlags usage, Buffer& out);
        void release(Buffer& buffer);
        bool createShared();

        Capabilities m_capabilities;
        VkInstance m_instance = VK_NULL_HANDLE;
        VkPhysicalDevice m_physical = VK_NULL_HANDLE;
        VkDevice m_device = VK_NULL_HANDLE;
        VkQueue m_queue = VK_NULL_HANDLE;
        std::uint32_t m_family = 0;
        VkCommandPool m_pool = VK_NULL_HANDLE;
        static constexpr int kFrames = 3;
        static constexpr std::uint32_t kSetsPerFrame = 64;
        Frame m_frames[kFrames];
        int m_frame = 0;
        bool m_ownsDevice = false;
        VkSampler m_sampler = VK_NULL_HANDLE;
        VkRenderPass m_renderPass = VK_NULL_HANDLE;
        VkDescriptorSetLayout m_setLayout = VK_NULL_HANDLE;
        VkPipelineLayout m_layout = VK_NULL_HANDLE;
        VkShaderModule m_vertex = VK_NULL_HANDLE;
        std::map<std::uint64_t, Texture> m_textures;
        std::uint64_t m_nextHandle = 1;
    };

} // namespace XIME::Graphics::RHI::Vulkan
