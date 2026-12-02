// XIME on a host's own Vulkan device: shared images, no copies, no waiting between the host and XIME.
#include <XIME/Graphics/Backends/Vulkan.hpp>
#include <XIME/Graphics/Graphics.hpp>

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <cstring>
#include <functional>
#include <thread>
#include <vector>

using namespace XIME::Graphics;
using Pixels = std::vector<std::uint8_t>;

static int failures = 0;
static void check(bool ok, char const* what) {
    std::printf("%s %s\n", ok ? "ok  " : "FAIL", what);
    if (!ok) ++failures;
}
#define VK(call) do { if ((call) != VK_SUCCESS) { std::printf("FAIL Vulkan call at line %d\n", __LINE__); std::exit(1); } } while (0)

// A minimal host renderer.
struct Host {
    RHI::Vulkan::HostDevice h;
    VkCommandPool pool{};

    struct Texture {
        VkImage image{};
        VkDeviceMemory memory{};
        VkImageView view{};
    };
    struct Buffer {
        VkBuffer buffer{};
        VkDeviceMemory memory{};
    };

    bool init() {
        VkApplicationInfo app{VK_STRUCTURE_TYPE_APPLICATION_INFO};
        app.apiVersion = VK_API_VERSION_1_0;
        VkInstanceCreateInfo ii{VK_STRUCTURE_TYPE_INSTANCE_CREATE_INFO};
        ii.pApplicationInfo = &app;
        if (vkCreateInstance(&ii, nullptr, &h.instance) != VK_SUCCESS) return false;
        std::uint32_t n = 0;
        vkEnumeratePhysicalDevices(h.instance, &n, nullptr);
        std::vector<VkPhysicalDevice> devices(n);
        vkEnumeratePhysicalDevices(h.instance, &n, devices.data());
        char const* wanted = std::getenv("XIME_VK_DEVICE");
        for (auto d : devices) {
            VkPhysicalDeviceProperties p;
            vkGetPhysicalDeviceProperties(d, &p);
            if (wanted && !std::strstr(p.deviceName, wanted)) continue;
            std::uint32_t families = 0;
            vkGetPhysicalDeviceQueueFamilyProperties(d, &families, nullptr);
            std::vector<VkQueueFamilyProperties> q(families);
            vkGetPhysicalDeviceQueueFamilyProperties(d, &families, q.data());
            for (std::uint32_t i = 0; i < families && !h.physicalDevice; ++i)
                if (q[i].queueFlags & VK_QUEUE_GRAPHICS_BIT) { h.physicalDevice = d; h.queueFamily = i; }
            if (h.physicalDevice) break;
        }
        if (!h.physicalDevice) return false;
        float const priority = 1.0f;
        VkDeviceQueueCreateInfo qi{VK_STRUCTURE_TYPE_DEVICE_QUEUE_CREATE_INFO};
        qi.queueFamilyIndex = h.queueFamily;
        qi.queueCount = 1;
        qi.pQueuePriorities = &priority;
        VkDeviceCreateInfo di{VK_STRUCTURE_TYPE_DEVICE_CREATE_INFO};
        di.queueCreateInfoCount = 1;
        di.pQueueCreateInfos = &qi;
        VK(vkCreateDevice(h.physicalDevice, &di, nullptr, &h.device));
        vkGetDeviceQueue(h.device, h.queueFamily, 0, &h.queue);
        VkCommandPoolCreateInfo pi{VK_STRUCTURE_TYPE_COMMAND_POOL_CREATE_INFO};
        pi.queueFamilyIndex = h.queueFamily;
        VK(vkCreateCommandPool(h.device, &pi, nullptr, &pool));
        return true;
    }

    VkDeviceMemory allocate(VkMemoryRequirements const& needs, VkMemoryPropertyFlags flags) {
        VkPhysicalDeviceMemoryProperties m;
        vkGetPhysicalDeviceMemoryProperties(h.physicalDevice, &m);
        for (std::uint32_t i = 0; i < m.memoryTypeCount; ++i)
            if ((needs.memoryTypeBits & (1u << i)) && (m.memoryTypes[i].propertyFlags & flags) == flags) {
                VkMemoryAllocateInfo info{VK_STRUCTURE_TYPE_MEMORY_ALLOCATE_INFO};
                info.allocationSize = needs.size;
                info.memoryTypeIndex = i;
                VkDeviceMemory memory{};
                VK(vkAllocateMemory(h.device, &info, nullptr, &memory));
                return memory;
            }
        std::exit(1);
    }

    // Submits without waiting. Command buffers live until the pool is destroyed.
    void submit(std::function<void(VkCommandBuffer)> const& record) {
        VkCommandBufferAllocateInfo ai{VK_STRUCTURE_TYPE_COMMAND_BUFFER_ALLOCATE_INFO};
        ai.commandPool = pool;
        ai.commandBufferCount = 1;
        VkCommandBuffer c{};
        VK(vkAllocateCommandBuffers(h.device, &ai, &c));
        VkCommandBufferBeginInfo begin{VK_STRUCTURE_TYPE_COMMAND_BUFFER_BEGIN_INFO};
        VK(vkBeginCommandBuffer(c, &begin));
        barrier(c);
        record(c);
        barrier(c);
        VK(vkEndCommandBuffer(c));
        VkSubmitInfo s{VK_STRUCTURE_TYPE_SUBMIT_INFO};
        s.commandBufferCount = 1;
        s.pCommandBuffers = &c;
        VK(vkQueueSubmit(h.queue, 1, &s, VK_NULL_HANDLE));
    }

    static void barrier(VkCommandBuffer c) {
        VkMemoryBarrier b{VK_STRUCTURE_TYPE_MEMORY_BARRIER};
        b.srcAccessMask = VK_ACCESS_MEMORY_WRITE_BIT;
        b.dstAccessMask = VK_ACCESS_MEMORY_READ_BIT | VK_ACCESS_MEMORY_WRITE_BIT | VK_ACCESS_HOST_READ_BIT;
        vkCmdPipelineBarrier(c, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT,
                             VK_PIPELINE_STAGE_ALL_COMMANDS_BIT | VK_PIPELINE_STAGE_HOST_BIT, 0, 1, &b, 0, nullptr, 0, nullptr);
    }

    Texture texture(int w, int h_) {
        Texture t;
        VkImageCreateInfo i{VK_STRUCTURE_TYPE_IMAGE_CREATE_INFO};
        i.imageType = VK_IMAGE_TYPE_2D;
        i.format = VK_FORMAT_R8G8B8A8_UNORM;
        i.extent = {static_cast<std::uint32_t>(w), static_cast<std::uint32_t>(h_), 1};
        i.mipLevels = i.arrayLayers = 1;
        i.samples = VK_SAMPLE_COUNT_1_BIT;
        i.usage = VK_IMAGE_USAGE_SAMPLED_BIT | VK_IMAGE_USAGE_COLOR_ATTACHMENT_BIT | VK_IMAGE_USAGE_TRANSFER_SRC_BIT
                  | VK_IMAGE_USAGE_TRANSFER_DST_BIT;
        VK(vkCreateImage(h.device, &i, nullptr, &t.image));
        VkMemoryRequirements needs;
        vkGetImageMemoryRequirements(h.device, t.image, &needs);
        t.memory = allocate(needs, VK_MEMORY_PROPERTY_DEVICE_LOCAL_BIT);
        VK(vkBindImageMemory(h.device, t.image, t.memory, 0));
        VkImageViewCreateInfo v{VK_STRUCTURE_TYPE_IMAGE_VIEW_CREATE_INFO};
        v.image = t.image;
        v.viewType = VK_IMAGE_VIEW_TYPE_2D;
        v.format = i.format;
        v.subresourceRange = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 1, 0, 1};
        VK(vkCreateImageView(h.device, &v, nullptr, &t.view));
        submit([&](VkCommandBuffer c) {
            VkImageMemoryBarrier b{VK_STRUCTURE_TYPE_IMAGE_MEMORY_BARRIER};
            b.newLayout = VK_IMAGE_LAYOUT_GENERAL;
            b.dstAccessMask = VK_ACCESS_MEMORY_WRITE_BIT;
            b.srcQueueFamilyIndex = b.dstQueueFamilyIndex = VK_QUEUE_FAMILY_IGNORED;
            b.image = t.image;
            b.subresourceRange = v.subresourceRange;
            vkCmdPipelineBarrier(c, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, VK_PIPELINE_STAGE_ALL_COMMANDS_BIT, 0, 0, nullptr, 0,
                                 nullptr, 1, &b);
        });
        return t;
    }

    Buffer buffer(size_t size) {
        Buffer b;
        VkBufferCreateInfo i{VK_STRUCTURE_TYPE_BUFFER_CREATE_INFO};
        i.size = size;
        i.usage = VK_BUFFER_USAGE_TRANSFER_SRC_BIT | VK_BUFFER_USAGE_TRANSFER_DST_BIT;
        VK(vkCreateBuffer(h.device, &i, nullptr, &b.buffer));
        VkMemoryRequirements needs;
        vkGetBufferMemoryRequirements(h.device, b.buffer, &needs);
        b.memory = allocate(needs, VK_MEMORY_PROPERTY_HOST_VISIBLE_BIT | VK_MEMORY_PROPERTY_HOST_COHERENT_BIT);
        VK(vkBindBufferMemory(h.device, b.buffer, b.memory, 0));
        return b;
    }
    void fill(Buffer const& b, Pixels const& p) {
        void* m{};
        VK(vkMapMemory(h.device, b.memory, 0, VK_WHOLE_SIZE, 0, &m));
        std::memcpy(m, p.data(), p.size());
        vkUnmapMemory(h.device, b.memory);
    }
    Pixels contents(Buffer const& b, size_t size) {
        Pixels p(size);
        void* m{};
        VK(vkMapMemory(h.device, b.memory, 0, VK_WHOLE_SIZE, 0, &m));
        std::memcpy(p.data(), m, size);
        vkUnmapMemory(h.device, b.memory);
        return p;
    }
    static VkBufferImageCopy region(int w, int h_) {
        VkBufferImageCopy r{};
        r.imageSubresource = {VK_IMAGE_ASPECT_COLOR_BIT, 0, 0, 1};
        r.imageExtent = {static_cast<std::uint32_t>(w), static_cast<std::uint32_t>(h_), 1};
        return r;
    }
    void upload(Buffer const& from, VkImage to, int w, int h_) {
        submit([&](VkCommandBuffer c) {
            auto const r = region(w, h_);
            vkCmdCopyBufferToImage(c, from.buffer, to, VK_IMAGE_LAYOUT_GENERAL, 1, &r);
        });
    }
    void download(VkImage from, Buffer const& to, int w, int h_) {
        submit([&](VkCommandBuffer c) {
            auto const r = region(w, h_);
            vkCmdCopyImageToBuffer(c, from, VK_IMAGE_LAYOUT_GENERAL, to.buffer, 1, &r);
        });
    }
    void destroy(Texture& t) {
        vkDestroyImageView(h.device, t.view, nullptr);
        vkDestroyImage(h.device, t.image, nullptr);
        vkFreeMemory(h.device, t.memory, nullptr);
    }
    void destroy(Buffer& b) {
        vkDestroyBuffer(h.device, b.buffer, nullptr);
        vkFreeMemory(h.device, b.memory, nullptr);
    }
};

constexpr int kW = 96, kH = 64, kFrames = 12; // more frames than XIME keeps in flight
// Pacing depends on how fast frames arrive: above about 460 per second nothing is generated. Spacing frames 5 ms apart
// with the loosest (clamped) limits makes every frame generate.
constexpr NGFG::FramePacingConfig kAlwaysGenerate{
    .targetRefreshHz = 480.0f, .maxAddedLatencyMs = 100.0f, .minRealFPS = 10.0f, .smoothingAlpha = 0.5f};
static void paceFrame() { std::this_thread::sleep_for(std::chrono::milliseconds(5)); }

static Pixels frame(int n) {
    Pixels p(kW * kH * 4);
    for (int y = 0; y < kH; ++y)
        for (int x = 0; x < kW; ++x) {
            std::uint8_t* c = &p[static_cast<size_t>((y * kW + x) * 4)];
            bool const box = x >= 8 + n * 5 && x < 32 + n * 5 && y >= 20 && y < 44;
            c[0] = static_cast<std::uint8_t>(box ? 250 : x * 255 / kW);
            c[1] = static_cast<std::uint8_t>(box ? (x + n) * 9 : y * 255 / kH);
            c[2] = static_cast<std::uint8_t>(((x / 8 + y / 8 + n) & 1) ? 220 : 30);
            c[3] = 255;
        }
    return p;
}

struct Outputs {
    Pixels upscaled, blurred, generated;
};

int main() {
    Host host;
    if (!host.init()) {
        std::puts("SKIP: no Vulkan device");
        return 77;
    }
    RHI::Vulkan::HostDevice broken = host.h;
    broken.queue = VK_NULL_HANDLE;
    std::string error;
    check(!RHI::Vulkan::createDevice(broken, &error) && !error.empty(), "missing handles are reported");
    broken = host.h;
    broken.queueFamily = 1000;
    check(!RHI::Vulkan::createDevice(broken), "bad queue family is rejected");

    // The reference must come from the same GPU as the host: GPUs round differently.
    VkPhysicalDeviceProperties properties;
    vkGetPhysicalDeviceProperties(host.h.physicalDevice, &properties);
    setenv("XIME_VK_DEVICE", properties.deviceName, 1);
    std::printf("     %s\n", properties.deviceName);

    // Reference: XIME's own device, waiting after every frame.
    std::vector<Outputs> expected(kFrames);
    {
        auto own = Device::create(Backend::Vulkan);
        check(own != nullptr, "own device");
        if (!own) return 1;
        auto upscaler = NGPER::createUpscaler(*own, NGPER::Runtime::QualityPreset::Quality);
        auto glass = XIME::Graphics::Blur::createGlassEffect(*own);
        auto generator = NGFG::createFrameGenerator(*own, kAlwaysGenerate);
        auto read = [&](Image i) {
            Pixels p(static_cast<size_t>(i.width) * static_cast<size_t>(i.height) * 4);
            if (!i || !own->readImage(i, p)) p.clear();
            return p;
        };
        for (int n = 0; n < kFrames; ++n) {
            Image source = own->createImage(kW, kH, frame(n));
            expected[n].upscaled = read(upscaler->process(source, kW * 2, kH * 2));
            paceFrame();
            generator->submit({.color = source});
            if (n > 0) expected[n].generated = read(generator->generate());
            expected[n].blurred = read(glass->composite(glass->blur(source), source) ? source : Image{}); // changes source
            own->destroyImage(source);
        }
    }

    {
        auto device = RHI::Vulkan::createDevice(host.h, &error);
        check(device != nullptr && device->capabilities().backend == Backend::Vulkan, "device on the host's Vulkan");
        if (!device) return 1;
        Host::Texture shared = host.texture(kW, kH);
        Image const imported = RHI::Vulkan::importImage(*device, shared.image, shared.view, kW, kH);
        check(static_cast<bool>(imported), "import");
        check(!RHI::Vulkan::importImage(*device, VK_NULL_HANDLE, shared.view, kW, kH)
                  && !RHI::Vulkan::importImage(*device, shared.image, shared.view, 0, kH), "bad imports are rejected");
        check(RHI::Vulkan::nativeImage(*device, imported).image == shared.image
                  && !RHI::Vulkan::nativeImage(*device, {12345, 1, 1}).image, "native handles");

        auto upscaler = NGPER::createUpscaler(*device, NGPER::Runtime::QualityPreset::Quality);
        auto glass = XIME::Graphics::Blur::createGlassEffect(*device);
        auto generator = NGFG::createFrameGenerator(*device, kAlwaysGenerate);
        std::vector<Host::Buffer> staging, up, blurred, generated;
        for (int n = 0; n < kFrames; ++n) {
            staging.push_back(host.buffer(kW * kH * 4));
            host.fill(staging.back(), frame(n));
            up.push_back(host.buffer(kW * kH * 16));
            blurred.push_back(host.buffer(kW * kH * 4));
            generated.push_back(host.buffer(kW * kH * 4));
        }
        bool ran = true;
        // Nothing here waits: the host rewrites the shared image each frame while earlier work may still be running.
        for (int n = 0; n < kFrames; ++n) {
            host.upload(staging[n], shared.image, kW, kH);
            Image const big = upscaler->process(imported, kW * 2, kH * 2);
            ran = ran && big;
            if (big) host.download(RHI::Vulkan::nativeImage(*device, big).image, up[n], kW * 2, kH * 2);
            paceFrame();
            generator->submit({.color = imported});
            if (n > 0) {
                Image const middle = generator->generate();
                ran = ran && middle;
                if (middle) host.download(RHI::Vulkan::nativeImage(*device, middle).image, generated[n], kW, kH);
            }
            ran = ran && glass->composite(glass->blur(imported), imported); // XIME draws into the host's image
            host.download(shared.image, blurred[n], kW, kH);
        }
        check(ran, "all effect calls succeeded");
        VK(vkQueueWaitIdle(host.h.queue));
        int badUp = 0, badBlur = 0, badGen = 0;
        for (int n = 0; n < kFrames; ++n) {
            badUp += host.contents(up[n], kW * kH * 16) != expected[n].upscaled;
            badBlur += host.contents(blurred[n], kW * kH * 4) != expected[n].blurred;
            if (n > 0) badGen += host.contents(generated[n], kW * kH * 4) != expected[n].generated;
        }
        std::printf("     wrong frames: upscaled %d, glass %d, generated %d of %d\n", badUp, badBlur, badGen, kFrames);
        check(badUp == 0, "upscaled frames match, read by the host");
        check(badBlur == 0, "glass drawn into the host image matches");
        check(badGen == 0, "generated frames match");

        Pixels viaXime(kW * kH * 4);
        check(device->readImage(imported, viaXime) && viaXime == expected[kFrames - 1].blurred, "readImage on an import");
        device->destroyImage(imported);
        check(!RHI::Vulkan::nativeImage(*device, imported).image && !device->readImage(imported, viaXime), "import released");
        upscaler.reset();
        glass.reset();
        generator.reset();
        device.reset();
        // The host's image and device are untouched by all that.
        host.download(shared.image, blurred[0], kW, kH);
        check(vkQueueWaitIdle(host.h.queue) == VK_SUCCESS && host.contents(blurred[0], kW * kH * 4) == viaXime,
              "the host device survives XIME");
        host.destroy(shared);
        for (auto* list : {&staging, &up, &blurred, &generated})
            for (auto& b : *list) host.destroy(b);
    }
    vkDestroyCommandPool(host.h.device, host.pool, nullptr);
    vkDestroyDevice(host.h.device, nullptr);
    vkDestroyInstance(host.h.instance, nullptr);
    std::printf("%d failure(s)\n", failures);
    return failures == 0 ? 0 : 1;
}
