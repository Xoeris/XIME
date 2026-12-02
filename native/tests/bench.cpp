// Time per effect call, per backend. Not a test: run bench by hand. The final read waits for the GPU.
#include <XIME/Graphics/Graphics.hpp>

#include "egl_context.h"

#include <chrono>
#include <cstdio>
#include <thread>
#include <vector>

using namespace XIME::Graphics;
using Clock = std::chrono::steady_clock;

static double ms(Clock::duration d) { return std::chrono::duration<double, std::milli>(d).count(); }

// `call` returns its output image. Prints the CPU time spent inside the calls and the total until the GPU is done.
template <class Call>
static void measure(Device& device, char const* name, Call call) {
    constexpr int kWarmup = 5, kFrames = 100;
    Image out;
    std::vector<std::uint8_t> pixels;
    auto wait = [&] {
        pixels.resize(static_cast<size_t>(out.width) * static_cast<size_t>(out.height) * 4);
        if (!out || !device.readImage(out, pixels)) std::printf("  %s: FAILED\n", name);
    };
    for (int i = 0; i < kWarmup; ++i) out = call(i);
    wait();
    auto const readStart = Clock::now();
    wait();
    double const readCost = ms(Clock::now() - readStart);

    auto const start = Clock::now();
    for (int i = 0; i < kFrames; ++i) out = call(i);
    double const cpu = ms(Clock::now() - start);
    wait();
    double const total = ms(Clock::now() - start) - readCost;
    std::printf("  %-22s cpu %7.2f ms   finished %7.2f ms per call\n", name, cpu / kFrames, total / kFrames);
}

static void run(Device& device) {
    std::printf("%s | %s\n", device.capabilities().deviceName.c_str(), device.capabilities().apiVersion.c_str());
    std::vector<std::uint8_t> pixels(960 * 540 * 4);
    for (size_t i = 0; i < pixels.size(); ++i) pixels[i] = static_cast<std::uint8_t>(i * 7 + i / 3840);
    Image const source = device.createImage(960, 540, pixels);
    {
        auto upscaler = NGPER::createUpscaler(device, NGPER::Runtime::QualityPreset::Performance);
        measure(device, "NGPER performance", [&](int) { return upscaler->process(source, 1920, 1080); });
    }
    {
        auto upscaler = NGPER::createUpscaler(device, NGPER::Runtime::QualityPreset::Quality);
        measure(device, "NGPER quality", [&](int) { return upscaler->process(source, 1920, 1080); });
    }
    {
        auto glass = XIME::Graphics::Blur::createGlassEffect(device);
        measure(device, "glass blur", [&](int) { return glass->blur(source); });
    }
    {
        // NGFG only generates when frames are spaced out, so each call is timed alone, up to the GPU finishing.
        auto generator = NGFG::createFrameGenerator(device, {.targetRefreshHz = 480.0f, .maxAddedLatencyMs = 100.0f,
                                                             .minRealFPS = 10.0f, .smoothingAlpha = 0.5f});
        std::vector<std::uint8_t> output(pixels.size());
        generator->submit({.color = source});
        double total = 0, readCost = 0;
        int generated = 0;
        constexpr int kFrames = 60;
        for (int i = 0; i < kFrames; ++i) {
            std::this_thread::sleep_for(std::chrono::milliseconds(5));
            auto const start = Clock::now();
            generated += generator->submit({.color = source}).shouldGenerate;
            Image const out = generator->generate();
            bool const ok = out && device.readImage(out, output);
            auto const middle = Clock::now();
            if (ok) device.readImage(out, output);
            total += ms(middle - start);
            readCost += ms(Clock::now() - middle);
        }
        std::printf("  %-22s finished %7.2f ms per frame (motion estimated in %d of %d)\n", "NGFG submit+generate",
                    (total - readCost) / kFrames, generated, kFrames);
    }
    device.destroyImage(source);
}

int main() {
    if (auto vulkan = Device::create(Backend::Vulkan)) run(*vulkan);
    if (initContext(64))
        if (auto gles = Device::create(Backend::OpenGLES)) run(*gles);
}
