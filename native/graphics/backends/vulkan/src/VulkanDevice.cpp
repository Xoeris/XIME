#include "VulkanDevice.hpp"

#include "Backends.hpp"

#include <cstdlib>
#include <cstring>
#include <format>
#include <vector>

namespace XIME::Graphics::RHI::Vulkan {

    namespace {

        constexpr VkFormat kFormat = VK_FORMAT_R8G8B8A8_UNORM; // colour attachment and linear sampling are mandatory
        constexpr std::uint32_t kPushLimit = 128;
        constexpr std::uint32_t kVertexSpirv[] =
#include "fullscreen.vert.spv.inc"
            ;

        size_t byteSize(int width, int height) {
            return static_cast<size_t>(width) * static_cast<size_t>(height) * 4;
        }

        // Makes everything written before visible to everything after.
        void fullBarrier(VkCommandBuffer commands) {
            VkMemoryBarrier barrier{VK_STRUCTURE_TYPE_MEMORY_BARRIER};
            barrier.srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT;
            barrier.dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT | VK_ACCESS_HOST_READ_BIT;
            vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                                 VK_PIPELINE_STAGE_ALL_COMMANDS_BIT | VK_PIPELINE_STAGE_HOST_BIT, 0, 1, &barrier, 0, nullptr,
                                 0, nullptr);
        }

        VkBufferImageCopy wholeImage(int width, int height) {
            VkBufferImageCopy copy{};
            copy.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
            copy.imageExtent = {static_cast<std::uint32_t>(width), static_cast<std::uint32_t>(height), 1};
            return copy;
        }

        int rank(VkPhysicalDeviceType type) {
            switch (type) {
                case VK_PHYSICAL_DEVICE_TYPE_DISCRETE_GPU: return 3;
                case VK_PHYSICAL_DEVICE_TYPE_INTEGRATED_GPU: return 2;
                case VK_PHYSICAL_DEVICE_TYPE_VIRTUAL_GPU: return 1;
                default: return 0;
            }
        }

    } // namespace

    bool VulkanDevice::init(std::string& error) {
        VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
        app.pEngineName = "XIME";
        app.apiVersion = VK_API_VERSION_1_0;
        VkInstanceCreateInfo instanceInfo{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
        instanceInfo.pApplicationInfo = &app;
        if (vkCreateInstance(&instanceInfo, nullptr, &m_instance) != VK_SUCCESS) {
            error = "no Vulkan driver";
            return false;
        }

        std::uint32_t count = 0;
        vkEnumeratePhysicalDevices(m_instance, &count, nullptr);
        std::vector<VkPhysicalDevice> devices(count);
        vkEnumeratePhysicalDevices(m_instance, &count, devices.data());

        // XIME_VK_DEVICE=<part of the name> picks a GPU, mainly for testing.
        char const* wanted = std::getenv("XIME_VK_DEVICE");
        VkPhysicalDeviceProperties chosen{};
        for (VkPhysicalDevice candidate : devices) {
            VkPhysicalDeviceProperties properties;
            vkGetPhysicalDeviceProperties(candidate, &properties);
            if (wanted && !std::strstr(properties.deviceName, wanted)) continue;
            std::uint32_t families = 0;
            vkGetPhysicalDeviceQueueFamilyProperties(candidate, &families, nullptr);
            std::vector<VkQueueFamilyProperties> queues(families);
            vkGetPhysicalDeviceQueueFamilyProperties(candidate, &families, queues.data());
            for (std::uint32_t i = 0; i < families; ++i) {
                if (!(queues[i].queueFlags & VK_QUEUE_GRAPHICS_BIT)) continue;
                if (!m_physical || rank(properties.deviceType) > rank(chosen.deviceType)) {
                    m_physical = candidate;
                    m_family = i;
                    chosen = properties;
                }
                break;
            }
        }
        if (!m_physical) {
            error = "no suitable Vulkan device";
            return false;
        }

        float const priority = 1.0f;
        VkDeviceQueueCreateInfo queueInfo{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
        queueInfo.queueFamilyIndex = m_family;
        queueInfo.queueCount = 1;
        queueInfo.pQueuePriorities = &priority;
        VkDeviceCreateInfo deviceInfo{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};
        deviceInfo.queueCreateInfoCount = 1;
        deviceInfo.pQueueCreateInfos = &queueInfo;
        if (vkCreateDevice(m_physical, &deviceInfo, nullptr, &m_device) != VK_SUCCESS) {
            error = "Vulkan device setup failed";
            return false;
        }
        m_ownsDevice = true;
        vkGetDeviceQueue(m_device, m_family, 0, &m_queue);
        if (!describe(chosen)) {
            error = "Vulkan device setup failed";
            return false;
        }
        return true;
    }

    bool VulkanDevice::adopt(HostDevice const& host, std::string& error) {
        if (!host.instance || !host.physicalDevice || !host.device || !host.queue) {
            error = "missing host Vulkan handle";
            return false;
        }
        std::uint32_t families = 0;
        vkGetPhysicalDeviceQueueFamilyProperties(host.physicalDevice, &families, nullptr);
        std::vector<VkQueueFamilyProperties> queues(families);
        vkGetPhysicalDeviceQueueFamilyProperties(host.physicalDevice, &families, queues.data());
        if (host.queueFamily >= families || !(queues[host.queueFamily].queueFlags & VK_QUEUE_GRAPHICS_BIT)) {
            error = "the queue family does not support graphics";
            return false;
        }
        m_physical = host.physicalDevice;
        m_device = host.device;
        m_queue = host.queue;
        m_family = host.queueFamily;
        VkPhysicalDeviceProperties properties;
        vkGetPhysicalDeviceProperties(m_physical, &properties);
        if (!describe(properties)) {
            error = "Vulkan device setup failed";
            return false;
        }
        return true;
    }

    bool VulkanDevice::describe(VkPhysicalDeviceProperties const& chosen) {
        if (!createShared()) return false;
        m_capabilities.backend = Backend::Vulkan;
        m_capabilities.deviceName = chosen.deviceName;
        m_capabilities.apiVersion = std::format("Vulkan {}.{}.{}", VK_VERSION_MAJOR(chosen.apiVersion),
                                                VK_VERSION_MINOR(chosen.apiVersion), VK_VERSION_PATCH(chosen.apiVersion));
        m_capabilities.maxImageSize = static_cast<int>(chosen.limits.maxImageDimension2D);
        return true;
    }

    // Objects every operation and pipeline shares.
    bool VulkanDevice::createShared() {
        VkCommandPoolCreateInfo pool{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
        pool.flags = VK_COMMAND_POOL_CREATE_RESET_COMMAND_BUFFER_BIT;
        pool.queueFamilyIndex = m_family;
        if (vkCreateCommandPool(m_device, &pool, nullptr, &m_pool) != VK_SUCCESS) return false;
        VkCommandBufferAllocateInfo commands{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
        commands.commandPool = m_pool;
        commands.level = VK_COMMAND_BUFFER_LEVEL_PRIMARY;
        commands.commandBufferCount = 1;
        VkFenceCreateInfo fence{VK_STRUCTURE_TYPE_FENCE_CREATE_INFO};
        VkDescriptorPoolSize size{VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, kMaxInputs * kSetsPerFrame};
        VkDescriptorPoolCreateInfo descriptors{VK_STRUCTURE_TYPE_DESCRIPTOR_POOL_CREATE_INFO};
        descriptors.maxSets = kSetsPerFrame;
        descriptors.poolSizeCount = 1;
        descriptors.pPoolSizes = &size;
        for (Frame& frame : m_frames)
            if (vkAllocateCommandBuffers(m_device, &commands, &frame.commands) != VK_SUCCESS
                || vkCreateFence(m_device, &fence, nullptr, &frame.fence) != VK_SUCCESS
                || vkCreateDescriptorPool(m_device, &descriptors, nullptr, &frame.descriptors) != VK_SUCCESS)
                return false;

        VkSamplerCreateInfo sampler{VK_STRUCTURE_TYPE_SAMPLER_CREATE_INFO};
        sampler.magFilter = sampler.minFilter = VK_FILTER_LINEAR;
        sampler.addressModeU = sampler.addressModeV = sampler.addressModeW = VK_SAMPLER_ADDRESS_MODE_CLAMP_TO_EDGE;
        if (vkCreateSampler(m_device, &sampler, nullptr, &m_sampler) != VK_SUCCESS) return false;

        VkAttachmentDescription attachment{};
        attachment.format = kFormat;
        attachment.samples = VK_SAMPLE_COUNT_1_BIT;
        attachment.loadOp = VK_ATTACHMENT_LOAD_OP_LOAD; // blending needs the previous contents
        attachment.storeOp = VK_ATTACHMENT_STORE_OP_STORE;
        attachment.stencilLoadOp = VK_ATTACHMENT_LOAD_OP_DONT_CARE;
        attachment.stencilStoreOp = VK_ATTACHMENT_STORE_OP_DONT_CARE;
        attachment.initialLayout = attachment.finalLayout = VK_IMAGE_LAYOUT_GENERAL;
        VkAttachmentReference reference{0, VK_IMAGE_LAYOUT_GENERAL};
        VkSubpassDescription subpass{};
        subpass.pipelineBindPoint = VK_PIPELINE_BIND_POINT_GRAPHICS;
        subpass.colorAttachmentCount = 1;
        subpass.pColorAttachments = &reference;
        VkRenderPassCreateInfo pass{VK_STRUCTURE_TYPE_RENDER_PASS_CREATE_INFO};
        pass.attachmentCount = 1;
        pass.pAttachments = &attachment;
        pass.subpassCount = 1;
        pass.pSubpasses = &subpass;
        if (vkCreateRenderPass(m_device, &pass, nullptr, &m_renderPass) != VK_SUCCESS) return false;

        VkDescriptorSetLayoutBinding bindings[kMaxInputs];
        for (std::uint32_t i = 0; i < kMaxInputs; ++i)
            bindings[i] = {i, VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER, 1, VK_SHADER_STAGE_FRAGMENT_BIT, nullptr};
        VkDescriptorSetLayoutCreateInfo setLayout{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_LAYOUT_CREATE_INFO};
        setLayout.bindingCount = kMaxInputs;
        setLayout.pBindings = bindings;
        if (vkCreateDescriptorSetLayout(m_device, &setLayout, nullptr, &m_setLayout) != VK_SUCCESS) return false;
        VkPushConstantRange range{VK_SHADER_STAGE_FRAGMENT_BIT, 0, kPushLimit};
        VkPipelineLayoutCreateInfo layout{VK_STRUCTURE_TYPE_PIPELINE_LAYOUT_CREATE_INFO};
        layout.setLayoutCount = 1;
        layout.pSetLayouts = &m_setLayout;
        layout.pushConstantRangeCount = 1;
        layout.pPushConstantRanges = &range;
        if (vkCreatePipelineLayout(m_device, &layout, nullptr, &m_layout) != VK_SUCCESS) return false;

        VkShaderModuleCreateInfo vertex{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
        vertex.codeSize = sizeof(kVertexSpirv);
        vertex.pCode = kVertexSpirv;
        return vkCreateShaderModule(m_device, &vertex, nullptr, &m_vertex) == VK_SUCCESS;
    }

    VulkanDevice::~VulkanDevice() {
        if (m_device) {
            finish();
            for (auto& [handle, texture] : m_textures) release(texture);
            vkDestroyShaderModule(m_device, m_vertex, nullptr);
            vkDestroyPipelineLayout(m_device, m_layout, nullptr);
            vkDestroyDescriptorSetLayout(m_device, m_setLayout, nullptr);
            vkDestroyRenderPass(m_device, m_renderPass, nullptr);
            vkDestroySampler(m_device, m_sampler, nullptr);
            for (Frame& frame : m_frames) {
                vkDestroyDescriptorPool(m_device, frame.descriptors, nullptr);
                vkDestroyFence(m_device, frame.fence, nullptr);
            }
            vkDestroyCommandPool(m_device, m_pool, nullptr); // frees the command buffers
            if (m_ownsDevice) vkDestroyDevice(m_device, nullptr);
        }
        if (m_instance) vkDestroyInstance(m_instance, nullptr);
    }

    bool VulkanDevice::allocate(VkMemoryRequirements const& needs, VkMemoryPropertyFlags flags, VkDeviceMemory& out) {
        VkPhysicalDeviceMemoryProperties memory;
        vkGetPhysicalDeviceMemoryProperties(m_physical, &memory);
        for (std::uint32_t i = 0; i < memory.memoryTypeCount; ++i) {
            if (!(needs.memoryTypeBits & (1u << i)) || (memory.memoryTypes[i].propertyFlags & flags) != flags) continue;
            VkMemoryAllocateInfo info{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
            info.allocationSize = needs.size;
            info.memoryTypeIndex = i;
            return vkAllocateMemory(m_device, &info, nullptr, &out) == VK_SUCCESS;
        }
        return false;
    }

    bool VulkanDevice::createStaging(VkDeviceSize size, VkBufferUsageFlags usage, Buffer& out) {
        VkBufferCreateInfo info{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
        info.size = size;
        info.usage = usage;
        if (vkCreateBuffer(m_device, &info, nullptr, &out.buffer) != VK_SUCCESS) return false;
        VkMemoryRequirements needs;
        vkGetBufferMemoryRequirements(m_device, out.buffer, &needs);
        if (!allocate(needs, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT, out.memory)
            || vkBindBufferMemory(m_device, out.buffer, out.memory, 0) != VK_SUCCESS) {
            release(out);
            return false;
        }
        return true;
    }

    void VulkanDevice::release(Buffer& buffer) {
        vkDestroyBuffer(m_device, buffer.buffer, nullptr);
        vkFreeMemory(m_device, buffer.memory, nullptr);
        buffer = {};
    }

    void VulkanDevice::release(Texture& texture) {
        vkDestroyFramebuffer(m_device, texture.framebuffer, nullptr);
        if (texture.kind != Kind::Imported) {
            vkDestroyImageView(m_device, texture.view, nullptr);
            vkDestroyImage(m_device, texture.image, nullptr);
            vkFreeMemory(m_device, texture.memory, nullptr);
        }
        texture = {};
    }

    VkCommandBuffer VulkanDevice::record() {
        Frame& frame = m_frames[m_frame];
        if (frame.recording) return frame.commands;
        if (!wait(frame) || vkResetDescriptorPool(m_device, frame.descriptors, 0) != VK_SUCCESS) return VK_NULL_HANDLE;
        frame.sets = 0;
        VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        begin.flags = VK_COMMAND_BUFFER_USAGE_ONE_TIME_SUBMIT_BIT;
        if (vkBeginCommandBuffer(frame.commands, &begin) != VK_SUCCESS) return VK_NULL_HANDLE;
        frame.recording = true;
        return frame.commands;
    }

    bool VulkanDevice::wait(Frame& frame) {
        if (!frame.pending) return true;
        if (vkWaitForFences(m_device, 1, &frame.fence, VK_TRUE, UINT64_MAX) != VK_SUCCESS) return false;
        frame.pending = false;
        return true;
    }

    bool VulkanDevice::flush() {
        Frame& frame = m_frames[m_frame];
        if (!frame.recording) return true;
        frame.recording = false;
        fullBarrier(frame.commands); // whatever follows on this queue, ours or the host's, sees the results
        if (vkEndCommandBuffer(frame.commands) != VK_SUCCESS) return false;
        VkSubmitInfo info{VK_STRUCTURE_TYPE_SUBMIT_INFO};
        info.commandBufferCount = 1;
        info.pCommandBuffers = &frame.commands;
        if (vkResetFences(m_device, 1, &frame.fence) != VK_SUCCESS
            || vkQueueSubmit(m_queue, 1, &info, frame.fence) != VK_SUCCESS)
            return false;
        frame.pending = true;
        m_frame = (m_frame + 1) % kFrames;
        return true;
    }

    bool VulkanDevice::finish() {
        bool ok = flush();
        for (Frame& frame : m_frames) ok = wait(frame) && ok;
        return ok;
    }

    bool VulkanDevice::ensureFramebuffer(Texture& t) {
        if (t.framebuffer) return true;
        VkFramebufferCreateInfo framebuffer{VK_STRUCTURE_TYPE_FRAMEBUFFER_CREATE_INFO};
        framebuffer.renderPass = m_renderPass;
        framebuffer.attachmentCount = 1;
        framebuffer.pAttachments = &t.view;
        framebuffer.width = static_cast<std::uint32_t>(t.width);
        framebuffer.height = static_cast<std::uint32_t>(t.height);
        framebuffer.layers = 1;
        return vkCreateFramebuffer(m_device, &framebuffer, nullptr, &t.framebuffer) == VK_SUCCESS;
    }

    Image VulkanDevice::makeImage(int width, int height, std::span<std::uint8_t const> pixels, Kind kind) {
        int const max = m_capabilities.maxImageSize;
        if (width <= 0 || height <= 0 || width > max || height > max) return {};
        if (!pixels.empty() && pixels.size() != byteSize(width, height)) return {};

        Texture t;
        t.width = width;
        t.height = height;
        t.kind = kind;
        Buffer staging;
        auto fail = [&]() -> Image {
            release(staging);
            release(t);
            return {};
        };

        VkImageCreateInfo info{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
        info.imageType = VK_IMAGE_TYPE_2D;
        info.format = kFormat;
        info.extent = {static_cast<std::uint32_t>(width), static_cast<std::uint32_t>(height), 1};
        info.mipLevels = info.arrayLayers = 1;
        info.samples = VK_SAMPLE_COUNT_1_BIT;
        info.tiling = VK_IMAGE_TILING_OPTIMAL;
        info.usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT
                     | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
        if (vkCreateImage(m_device, &info, nullptr, &t.image) != VK_SUCCESS) return fail();
        VkMemoryRequirements needs;
        vkGetImageMemoryRequirements(m_device, t.image, &needs);
        if (!allocate(needs, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT, t.memory)
            || vkBindImageMemory(m_device, t.image, t.memory, 0) != VK_SUCCESS)
            return fail();

        VkImageViewCreateInfo view{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
        view.image = t.image;
        view.viewType = VK_IMAGE_VIEW_TYPE_2D;
        view.format = kFormat;
        view.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        if (vkCreateImageView(m_device, &view, nullptr, &t.view) != VK_SUCCESS) return fail();
        if (!pixels.empty()) {
            void* mapped = nullptr;
            if (!createStaging(pixels.size(), VK_BUFFER_USAGE_TRANSFER_SRC_BIT, staging)
                || vkMapMemory(m_device, staging.memory, 0, VK_WHOLE_SIZE, 0, &mapped) != VK_SUCCESS)
                return fail();
            std::memcpy(mapped, pixels.data(), pixels.size());
            vkUnmapMemory(m_device, staging.memory);
        }

        VkCommandBuffer const commands = record();
        if (!commands) return fail();
        {
            fullBarrier(commands);
            VkImageMemoryBarrier toGeneral{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
            toGeneral.dstAccessMask = VK_ACCESS_TRANSFER_WRITE_BIT;
            toGeneral.oldLayout = VK_IMAGE_LAYOUT_UNDEFINED;
            toGeneral.newLayout = VK_IMAGE_LAYOUT_GENERAL;
            toGeneral.srcQueueFamilyIndex = toGeneral.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
            toGeneral.image = t.image;
            toGeneral.subresourceRange = view.subresourceRange;
            vkCmdPipelineBarrier(commands, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_TRANSFER_BIT, 0, 0,
                                 nullptr, 0, nullptr, 1, &toGeneral);
            if (pixels.empty()) {
                VkClearColorValue const zero{};
                vkCmdClearColorImage(commands, t.image, VK_IMAGE_LAYOUT_GENERAL, &zero, 1, &view.subresourceRange);
            } else {
                VkBufferImageCopy const copy = wholeImage(width, height);
                vkCmdCopyBufferToImage(commands, staging.buffer, t.image, VK_IMAGE_LAYOUT_GENERAL, 1, &copy);
            }
        }
        if (!finish()) return fail();
        release(staging);
        std::uint64_t const handle = m_nextHandle++;
        m_textures.emplace(handle, t);
        return {handle, width, height};
    }

    // Unlike raw GL names, handles are checked: unknown ones and wrong sizes are rejected.
    VulkanDevice::Texture const* VulkanDevice::find(Image image) const {
        auto const it = m_textures.find(image.handle);
        if (it == m_textures.end() || it->second.width != image.width || it->second.height != image.height) return nullptr;
        return &it->second;
    }

    VulkanDevice::Texture* VulkanDevice::find(Image image) {
        return const_cast<Texture*>(static_cast<VulkanDevice const*>(this)->find(image));
    }

    Image VulkanDevice::createImage(int width, int height, std::span<std::uint8_t const> pixels) {
        return makeImage(width, height, pixels, Kind::Created);
    }

    Image VulkanDevice::importImage(VkImage image, VkImageView view, int width, int height) {
        int const max = m_capabilities.maxImageSize;
        if (!image || !view || width <= 0 || height <= 0 || width > max || height > max) return {};
        Texture t;
        t.image = image;
        t.view = view;
        t.width = width;
        t.height = height;
        t.kind = Kind::Imported;
        std::uint64_t const handle = m_nextHandle++;
        m_textures.emplace(handle, t);
        return {handle, width, height};
    }

    NativeImage VulkanDevice::nativeImage(Image image) const {
        Texture const* t = find(image);
        return t ? NativeImage{t->image, t->view} : NativeImage{};
    }

    void VulkanDevice::erase(std::uint64_t handle) {
        auto const it = m_textures.find(handle);
        if (it == m_textures.end()) return;
        finish(); // the GPU may still be using it
        release(it->second);
        m_textures.erase(it);
    }

    void VulkanDevice::destroyImage(Image image) {
        auto const it = m_textures.find(image.handle);
        if (it != m_textures.end() && it->second.kind != Kind::Target) erase(image.handle);
    }

    void VulkanDevice::destroyTarget(Image image) { erase(image.handle); }

    bool VulkanDevice::readImage(Image image, std::span<std::uint8_t> out) {
        Texture const* t = find(image);
        if (!t || out.size() != byteSize(image.width, image.height)) return false;
        Buffer staging;
        if (!createStaging(out.size(), VK_BUFFER_USAGE_TRANSFER_DST_BIT, staging)) return false;
        VkCommandBuffer const commands = record();
        if (commands) {
            fullBarrier(commands);
            VkBufferImageCopy const copy = wholeImage(image.width, image.height);
            vkCmdCopyImageToBuffer(commands, t->image, VK_IMAGE_LAYOUT_GENERAL, staging.buffer, 1, &copy);
        }
        bool ok = commands && finish();
        void* mapped = nullptr;
        ok = ok && vkMapMemory(m_device, staging.memory, 0, VK_WHOLE_SIZE, 0, &mapped) == VK_SUCCESS;
        if (ok) {
            std::memcpy(out.data(), mapped, out.size());
            vkUnmapMemory(m_device, staging.memory);
        }
        release(staging);
        return ok;
    }

    bool VulkanDevice::createPipeline(std::span<std::uint32_t const> fragment, std::uint32_t pushSize, bool blend,
                                      Pipeline& out) {
        if (pushSize > kPushLimit) return false;
        VkShaderModuleCreateInfo moduleInfo{VK_STRUCTURE_TYPE_SHADER_MODULE_CREATE_INFO};
        moduleInfo.codeSize = fragment.size_bytes();
        moduleInfo.pCode = fragment.data();
        VkShaderModule module = VK_NULL_HANDLE;
        if (vkCreateShaderModule(m_device, &moduleInfo, nullptr, &module) != VK_SUCCESS) return false;

        VkPipelineShaderStageCreateInfo stages[2] = {{VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO},
                                                     {VK_STRUCTURE_TYPE_PIPELINE_SHADER_STAGE_CREATE_INFO}};
        stages[0].stage = VK_SHADER_STAGE_VERTEX_BIT;
        stages[0].module = m_vertex;
        stages[1].stage = VK_SHADER_STAGE_FRAGMENT_BIT;
        stages[1].module = module;
        stages[0].pName = stages[1].pName = "main";

        VkPipelineVertexInputStateCreateInfo vertexInput{VK_STRUCTURE_TYPE_PIPELINE_VERTEX_INPUT_STATE_CREATE_INFO};
        VkPipelineInputAssemblyStateCreateInfo assembly{VK_STRUCTURE_TYPE_PIPELINE_INPUT_ASSEMBLY_STATE_CREATE_INFO};
        assembly.topology = VK_PRIMITIVE_TOPOLOGY_TRIANGLE_LIST;
        VkPipelineViewportStateCreateInfo viewport{VK_STRUCTURE_TYPE_PIPELINE_VIEWPORT_STATE_CREATE_INFO};
        viewport.viewportCount = viewport.scissorCount = 1;
        VkPipelineRasterizationStateCreateInfo raster{VK_STRUCTURE_TYPE_PIPELINE_RASTERIZATION_STATE_CREATE_INFO};
        raster.polygonMode = VK_POLYGON_MODE_FILL;
        raster.cullMode = VK_CULL_MODE_NONE;
        raster.lineWidth = 1.0f;
        VkPipelineMultisampleStateCreateInfo multisample{VK_STRUCTURE_TYPE_PIPELINE_MULTISAMPLE_STATE_CREATE_INFO};
        multisample.rasterizationSamples = VK_SAMPLE_COUNT_1_BIT;
        VkPipelineColorBlendAttachmentState attachment{};
        attachment.blendEnable = blend;
        attachment.srcColorBlendFactor = attachment.srcAlphaBlendFactor = VK_BLEND_FACTOR_SRC_ALPHA;
        attachment.dstColorBlendFactor = attachment.dstAlphaBlendFactor = VK_BLEND_FACTOR_ONE_MINUS_SRC_ALPHA;
        attachment.colorWriteMask = VK_COLOR_COMPONENT_R_BIT | VK_COLOR_COMPONENT_G_BIT | VK_COLOR_COMPONENT_B_BIT
                                    | VK_COLOR_COMPONENT_A_BIT;
        VkPipelineColorBlendStateCreateInfo colour{VK_STRUCTURE_TYPE_PIPELINE_COLOR_BLEND_STATE_CREATE_INFO};
        colour.attachmentCount = 1;
        colour.pAttachments = &attachment;
        VkDynamicState const dynamic[] = {VK_DYNAMIC_STATE_VIEWPORT, VK_DYNAMIC_STATE_SCISSOR};
        VkPipelineDynamicStateCreateInfo dynamicInfo{VK_STRUCTURE_TYPE_PIPELINE_DYNAMIC_STATE_CREATE_INFO};
        dynamicInfo.dynamicStateCount = 2;
        dynamicInfo.pDynamicStates = dynamic;

        VkGraphicsPipelineCreateInfo info{VK_STRUCTURE_TYPE_GRAPHICS_PIPELINE_CREATE_INFO};
        info.stageCount = 2;
        info.pStages = stages;
        info.pVertexInputState = &vertexInput;
        info.pInputAssemblyState = &assembly;
        info.pViewportState = &viewport;
        info.pRasterizationState = &raster;
        info.pMultisampleState = &multisample;
        info.pColorBlendState = &colour;
        info.pDynamicState = &dynamicInfo;
        info.layout = m_layout;
        info.renderPass = m_renderPass;
        VkResult const result = vkCreateGraphicsPipelines(m_device, VK_NULL_HANDLE, 1, &info, nullptr, &out.handle);
        vkDestroyShaderModule(m_device, module, nullptr);
        out.pushSize = pushSize;
        return result == VK_SUCCESS;
    }

    void VulkanDevice::destroyPipeline(Pipeline& pipeline) {
        if (pipeline.handle) finish();
        vkDestroyPipeline(m_device, pipeline.handle, nullptr);
        pipeline = {};
    }

    bool VulkanDevice::draw(Pipeline const& pipeline, std::span<Image const> inputs, Image target, void const* push) {
        Texture* to = find(target);
        if (!pipeline.handle || !to || inputs.empty() || inputs.size() > kMaxInputs || !ensureFramebuffer(*to))
            return false;
        Texture const* first = find(inputs.front());
        if (!first || first == to) return false;
        VkImageView views[kMaxInputs];
        for (std::uint32_t i = 0; i < kMaxInputs; ++i) {
            Texture const* from = first;
            if (i < inputs.size() && inputs[i]) {
                from = find(inputs[i]);
                if (!from || from == to) return false;
            }
            views[i] = from->view;
        }

        if (m_frames[m_frame].sets == kSetsPerFrame && !flush()) return false;
        VkCommandBuffer const commands = record();
        if (!commands) return false;
        Frame& frame = m_frames[m_frame];

        // Each draw needs its own descriptor set: the earlier ones are not executed yet.
        VkDescriptorSetAllocateInfo allocation{VK_STRUCTURE_TYPE_DESCRIPTOR_SET_ALLOCATE_INFO};
        allocation.descriptorPool = frame.descriptors;
        allocation.descriptorSetCount = 1;
        allocation.pSetLayouts = &m_setLayout;
        VkDescriptorSet set = VK_NULL_HANDLE;
        if (vkAllocateDescriptorSets(m_device, &allocation, &set) != VK_SUCCESS) return false;
        ++frame.sets;
        VkDescriptorImageInfo images[kMaxInputs];
        VkWriteDescriptorSet writes[kMaxInputs];
        for (std::uint32_t i = 0; i < kMaxInputs; ++i) {
            images[i] = {m_sampler, views[i], VK_IMAGE_LAYOUT_GENERAL};
            writes[i] = {VK_STRUCTURE_TYPE_WRITE_DESCRIPTOR_SET};
            writes[i].dstSet = set;
            writes[i].dstBinding = i;
            writes[i].descriptorCount = 1;
            writes[i].descriptorType = VK_DESCRIPTOR_TYPE_COMBINED_IMAGE_SAMPLER;
            writes[i].pImageInfo = &images[i];
        }
        vkUpdateDescriptorSets(m_device, kMaxInputs, writes, 0, nullptr);

        fullBarrier(commands);
        VkRect2D const area{{0, 0}, {static_cast<std::uint32_t>(to->width), static_cast<std::uint32_t>(to->height)}};
        VkViewport const viewport{0, 0, static_cast<float>(to->width), static_cast<float>(to->height), 0, 1};
        VkRenderPassBeginInfo begin{VK_STRUCTURE_TYPE_RENDER_PASS_BEGIN_INFO};
        begin.renderPass = m_renderPass;
        begin.framebuffer = to->framebuffer;
        begin.renderArea = area;
        vkCmdBeginRenderPass(commands, &begin, VK_SUBPASS_CONTENTS_INLINE);
        vkCmdBindPipeline(commands, VK_PIPELINE_BIND_POINT_GRAPHICS, pipeline.handle);
        vkCmdSetViewport(commands, 0, 1, &viewport);
        vkCmdSetScissor(commands, 0, 1, &area);
        vkCmdBindDescriptorSets(commands, VK_PIPELINE_BIND_POINT_GRAPHICS, m_layout, 0, 1, &set, 0, nullptr);
        if (pipeline.pushSize)
            vkCmdPushConstants(commands, m_layout, VK_SHADER_STAGE_FRAGMENT_BIT, 0, pipeline.pushSize, push);
        vkCmdDraw(commands, 3, 1, 0, 0);
        vkCmdEndRenderPass(commands);
        return true;
    }

    std::unique_ptr<Device> createDevice(HostDevice const& host, std::string* error) {
        auto device = std::make_unique<VulkanDevice>();
        std::string why;
        if (!device->adopt(host, why)) {
            if (error) *error = why;
            return nullptr;
        }
        return device;
    }

    Image importImage(Device& device, VkImage image, VkImageView view, int width, int height) {
        if (device.capabilities().backend != Backend::Vulkan) return {};
        return static_cast<VulkanDevice&>(device).importImage(image, view, width, height);
    }

    NativeImage nativeImage(Device& device, Image image) {
        if (device.capabilities().backend != Backend::Vulkan) return {};
        return static_cast<VulkanDevice&>(device).nativeImage(image);
    }

} // namespace XIME::Graphics::RHI::Vulkan

namespace XIME::Graphics::RHI::Detail {

    std::unique_ptr<Device> createVulkanDevice(std::string* error) {
        auto device = std::make_unique<RHI::Vulkan::VulkanDevice>();
        std::string why;
        if (!device->init(why)) {
            if (error) *error = why;
            return nullptr;
        }
        return device;
    }

} // namespace XIME::Graphics::RHI::Detail
