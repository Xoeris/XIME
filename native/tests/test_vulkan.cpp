// The Vulkan backend through the neutral API, compared pixel by pixel with the OpenGL ES backend.
#include <XIME/Graphics/Graphics.hpp>

#include "egl_context.h"

#include <algorithm>
#include <chrono>
#include <cstdio>
#include <cstdlib>
#include <string>
#include <thread>
#include <vector>

using namespace XIME::Graphics;
using XIME::Graphics::Blur::GlassConfig;
using Pixels = std::vector<std::uint8_t>;


static int failures = 0;
static void check(bool ok, char const* what) {
    std::printf("%s %s\n", ok ? "ok  " : "FAIL", what);
    if (!ok) ++failures;
}

// Gradients, hard edges and a translucent corner, so sampling, orientation and blending all show up.
static Pixels pattern(int w, int h, int shift) {
    Pixels p(static_cast<size_t>(w * h * 4));
    for (int y = 0; y < h; ++y)
        for (int x = 0; x < w; ++x) {
            std::uint8_t* c = &p[static_cast<size_t>((y * w + x) * 4)];
            c[0] = static_cast<std::uint8_t>((x * 255 / w + shift) & 255);
            c[1] = static_cast<std::uint8_t>(y * 255 / h);
            c[2] = ((x / 8 + y / 8) & 1) ? 230 : 20;
            c[3] = (x < w / 3 && y < h / 4) ? 100 : 255;
        }
    return p;
}

static Pixels read(Device& device, Image image) {
    Pixels p(static_cast<size_t>(image.width * image.height * 4));
    if (!image || !device.readImage(image, p)) p.clear();
    return p;
}

// Largest difference in any channel, or 999 if the sizes differ.
static int difference(Pixels const& a, Pixels const& b) {
    if (a.empty() || a.size() != b.size()) return 999;
    int worst = 0;
    for (size_t i = 0; i < a.size(); ++i) worst = std::max(worst, std::abs(a[i] - b[i]));
    return worst;
}

struct Result {
    Pixels blurred, composited;
};

static Result glassRun(Device& device, GlassConfig const& config, int w, int h) {
    auto glass = XIME::Graphics::Blur::createGlassEffect(device, config);
    if (!glass) return {};
    Image source = device.createImage(w, h, pattern(w, h, 0));
    Image target = device.createImage(w, h, pattern(w, h, 97));
    Result r;
    Image blurred;
    for (int i = 0; i < 2; ++i) blurred = glass->blur(source); // the second call reuses the targets
    r.blurred = read(device, blurred);
    if (glass->composite(blurred, target)) r.composited = read(device, target);
    device.destroyImage(source);
    device.destroyImage(target);
    return r;
}

// Several frames, so the temporal passes use their history; includes a size change.
static std::vector<Pixels> upscaleRun(Device& device, NGPER::Runtime::QualityPreset preset) {
    auto upscaler = NGPER::createUpscaler(device, preset);
    if (!upscaler) return {};
    std::vector<Pixels> frames;
    auto step = [&](int shift, int w, int h, int outW, int outH) {
        Image source = device.createImage(w, h, pattern(w, h, shift));
        frames.push_back(read(device, upscaler->process(source, outW, outH)));
        device.destroyImage(source);
    };
    for (int i = 0; i < 4; ++i) step(i * 3, 64, 48, 128, 96);
    upscaler->resetHistory();
    step(40, 64, 48, 128, 96);
    step(43, 41, 27, 90, 61);
    step(46, 41, 27, 90, 61);
    return frames;
}

// A textured square moving across a background.
static Pixels moving(int left) {
    Pixels p = pattern(96, 64, 0);
    for (int y = 20; y < 44; ++y)
        for (int x = left; x < left + 24; ++x) {
            std::uint8_t* c = &p[static_cast<size_t>((y * 96 + x) * 4)];
            c[0] = 250;
            c[1] = static_cast<std::uint8_t>((x - left) * 10);
            c[2] = static_cast<std::uint8_t>((y - 20) * 10);
            c[3] = 255;
        }
    return p;
}

static std::vector<Pixels> generateRun(Device& device, bool extras) {
    // A long budget keeps pacing from skipping motion estimation on a slow machine.
    auto generator = NGFG::createFrameGenerator(device, {.maxAddedLatencyMs = 1000.0f, .minRealFPS = 1.0f});
    if (!generator) return {};
    Image motion, depth;
    if (extras) {
        motion = device.createImage(96, 64, pattern(96, 64, 128));
        depth = device.createImage(96, 64, pattern(96, 64, 60));
    }
    std::vector<Pixels> frames;
    for (int i = 0; i < 4; ++i) {
        Image color = device.createImage(96, 64, moving(10 + i * 6));
        std::this_thread::sleep_for(std::chrono::milliseconds(20));
        generator->submit({color, motion, depth});
        device.destroyImage(color); // the generator keeps its own copy
        if (i > 0)
            for (float t : {0.25f, 0.5f}) frames.push_back(read(device, generator->generate(t)));
    }
    return frames;
}

// Backends and GPUs round differently: up to 14 on one GPU, 25 and 1.1% across two GPUs. With XIME_VK_STRICT=1 the limits are tight
// enough to catch logic differences; use it where both backends compute alike (Intel: XIME_VK_DEVICE=Intel).
static void report(char const* what, char const* name, std::vector<Pixels> const& a, std::vector<Pixels> const& b) {
    int worst = a.empty() || a.size() != b.size() ? 999 : 0;
    size_t over = 0, total = 1;
    for (size_t f = 0; worst != 999 && f < a.size(); ++f) {
        worst = std::max(worst, difference(a[f], b[f]));
        if (worst == 999) break;
        total += a[f].size();
        for (size_t i = 0; i < a[f].size(); ++i) over += std::abs(a[f][i] - b[f][i]) > 4;
    }
    double const share = 100.0 * static_cast<double>(over) / static_cast<double>(total);
    std::printf("     %s %s: %zu frames, max difference %d, %.3f%% of values over 4\n", what, name, a.size(), worst, share);
    bool const strict = std::getenv("XIME_VK_STRICT") != nullptr;
    check(worst <= (strict ? 4 : 32) && share <= (strict ? 0.01 : 1.5), name);
}

int main() {
    std::string error;
    auto vulkan = Device::create(Backend::Vulkan, &error);
    if (!vulkan) {
        std::printf("SKIP: %s\n", error.c_str());
        return 77;
    }
    auto const& caps = vulkan->capabilities();
    std::printf("     %s | %s\n", caps.deviceName.c_str(), caps.apiVersion.c_str());
    check(caps.backend == Backend::Vulkan && caps.maxImageSize >= 4096, "capabilities");

    Pixels const source = pattern(37, 23, 0);
    Image image = vulkan->createImage(37, 23, source);
    check(difference(read(*vulkan, image), source) == 0, "image round trip (odd size)");
    Image blank = vulkan->createImage(5, 5);
    check(difference(read(*vulkan, blank), Pixels(100, 0)) == 0, "image without pixels is zeroed");
    check(!vulkan->createImage(0, 1) && !vulkan->createImage(caps.maxImageSize + 1, 1)
              && !vulkan->createImage(4, 4, source), "bad image arguments are rejected");
    Pixels small(4);
    Image forged{image.handle, 64, 64};
    check(!vulkan->readImage(image, small) && !vulkan->readImage({999, 1, 1}, small) && read(*vulkan, forged).empty(),
          "bad and forged handles are rejected");
    vulkan->destroyImage(image);
    check(read(*vulkan, image).empty(), "destroyed image is gone");

    {
        auto upscaler = NGPER::createUpscaler(*vulkan);
        auto generator = NGFG::createFrameGenerator(*vulkan);
        check(upscaler && generator, "upscaler (detected preset) and frame generator");
        Image a = vulkan->createImage(32, 32, pattern(32, 32, 0));
        check(upscaler && !upscaler->process({}, 64, 64) && !upscaler->process({999, 4, 4}, 64, 64)
                  && !upscaler->process(a, 0, 64), "upscaler rejects bad images");
        check(generator && !generator->submit({.color = {999, 4, 4}}).shouldGenerate && !generator->generate(),
              "frame generator rejects bad images");
        vulkan->destroyImage(a);
    }
    {
        auto glass = XIME::Graphics::Blur::createGlassEffect(*vulkan);
        Image a = vulkan->createImage(32, 32, pattern(32, 32, 0));
        Image out = glass ? glass->blur(a) : Image{};
        check(out && !glass->composite(a, a) && !glass->composite({}, a) && !glass->blur({}), "glass rejects bad images");
        vulkan->destroyImage(out);
        check(!read(*vulkan, out).empty(), "destroyImage leaves effect outputs alone");
    }

    if (!initContext(64)) {
        std::puts("     no EGL context: OpenGL ES comparison skipped");
    } else {
        auto gles = Device::create(Backend::OpenGLES);
        check(gles != nullptr, "OpenGL ES device");
        struct Case {
            char const* name;
            GlassConfig config;
            int width, height;
            int compositeLimit;
        };
        Case const cases[] = {
            // No grain or rounded shapes: the maths must agree.
            {"colour controls",
             {.tintColor = {0.9f, 0.2f, 0.1f, 0.35f}, .saturation = 1.6f, .brightness = 0.85f, .noiseIntensity = 0.0f,
              .opacity = 0.7f},
             101, 67, 3},
            // Grain and shape edges depend on float precision: the OpenGL ES shader asks for mediump, which mobile
            // GPUs honour (up to 9 of 255 seen on Adreno 830, 2 with the shader forced to highp).
            {"defaults", {}, 128, 96, 10},
            {"rounded corners and border",
             {.iterations = 2, .radius = 1.5f, .tintColor = {0.9f, 0.2f, 0.1f, 0.35f}, .saturation = 1.6f,
              .brightness = 0.85f, .noiseIntensity = 0.0f, .cornerRadius = 20.0f,
              .borderColor = {0.1f, 1.0f, 0.4f, 0.8f}, .borderWidth = 4.0f, .opacity = 0.7f},
             101, 67, 10},
            {"six iterations, tiny image", {.iterations = 6, .radius = 4.0f, .downsampleScale = 1.0f}, 33, 17, 10},
        };
        for (Case const& c : cases) {
            Result const a = gles ? glassRun(*gles, c.config, c.width, c.height) : Result{};
            Result const b = glassRun(*vulkan, c.config, c.width, c.height);
            int const blur = difference(a.blurred, b.blurred), composite = difference(a.composited, b.composited);
            std::printf("     %s: max difference blur %d, composite %d (of 255)\n", c.name, blur, composite);
            check(blur <= 3 && composite <= c.compositeLimit, c.name); // 3: GPUs round filtering differently
        }
        if (gles) {
            using Preset = NGPER::Runtime::QualityPreset;
            std::pair<char const*, Preset> const presets[] = {{"performance", Preset::Performance},
                {"balanced", Preset::Balanced}, {"quality", Preset::Quality}, {"ultra", Preset::Ultra}};
            for (auto const& [name, preset] : presets) {
                auto const a = upscaleRun(*gles, preset), b = upscaleRun(*vulkan, preset);
                report("NGPER", name, a, b);
            }
            report("NGFG", "colour only", generateRun(*gles, false), generateRun(*vulkan, false));
            report("NGFG", "with motion and depth", generateRun(*gles, true), generateRun(*vulkan, true));
        }
    }

    std::printf("%d failure(s)\n", failures);
    return failures == 0 ? 0 : 1;
}
