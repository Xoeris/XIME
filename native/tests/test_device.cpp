// The backend-neutral API as a consumer sees it: no OpenGL headers or types here (EGL only creates the context).
#include <XIME/Graphics/Graphics.hpp>

#include "egl_context.h"

#ifdef GL_ES_VERSION_2_0
#error "a backend-neutral XIME header pulled in OpenGL"
#endif

#include <chrono>
#include <cstdio>
#include <string>
#include <thread>
#include <vector>

using namespace XIME::Graphics;

static int failures = 0;
static void check(bool ok, char const* what) {
    std::printf("%s %s\n", ok ? "ok  " : "FAIL", what);
    if (!ok) ++failures;
}

static std::vector<std::uint8_t> solidPixels(int w, int h, std::uint8_t r, std::uint8_t g, std::uint8_t b) {
    std::vector<std::uint8_t> p;
    for (int i = 0; i < w * h; ++i) p.insert(p.end(), {r, g, b, 255});
    return p;
}

static bool isColour(Device& device, Image image, int r, int g, int b, int tolerance) {
    if (!image) return false;
    std::vector<std::uint8_t> p(static_cast<size_t>(image.width * image.height * 4));
    if (!device.readImage(image, p)) return false;
    for (size_t i = 0; i < p.size(); i += 4)
        if (std::abs(p[i] - r) > tolerance || std::abs(p[i + 1] - g) > tolerance || std::abs(p[i + 2] - b) > tolerance)
            return false;
    return true;
}

int main() {
    std::string error;
    check(!Device::create(Backend::OpenGLES, &error) && !error.empty(), "no context is reported");
    if (!initContext(64)) {
        std::puts("SKIP: no EGL OpenGL ES context");
        return 77;
    }
    auto device = Device::create(Backend::OpenGLES, &error);
    check(device != nullptr, "device");
    if (!device) return 1;
    auto const& caps = device->capabilities();
    std::printf("     %s | %s\n", caps.deviceName.c_str(), caps.apiVersion.c_str());
    check(caps.maxImageSize >= 2048 && !caps.deviceName.empty(), "capabilities");

    auto pixels = solidPixels(64, 64, 102, 153, 51);
    Image source = device->createImage(64, 64, pixels);
    check(source && isColour(*device, source, 102, 153, 51, 0), "image round trip");
    check(!device->createImage(0, 4) && !device->createImage(caps.maxImageSize + 1, 4)
              && !device->createImage(8, 8, pixels), "bad image arguments are rejected");
    std::vector<std::uint8_t> tooSmall(4);
    check(!device->readImage(source, tooSmall) && !device->readImage({}, tooSmall), "bad reads are rejected");

    {
        auto upscaler = NGPER::createUpscaler(*device, NGPER::Runtime::QualityPreset::Balanced);
        Image out = upscaler ? upscaler->process(source, 128, 96) : Image{};
        check(out.width == 128 && out.height == 96 && isColour(*device, out, 102, 153, 51, 24), "upscaler");
        check(upscaler && !upscaler->process({}, 128, 128) && !upscaler->process(source, 0, 128), "upscaler rejects bad input");
        device->destroyImage(out);
        check(isColour(*device, out, 102, 153, 51, 24), "destroyImage leaves effect outputs alone");
        check(NGPER::createUpscaler(*device) != nullptr, "upscaler with detected preset");

        auto generator = NGFG::createFrameGenerator(*device);
        check(generator && !generator->generate(), "no frame before two submissions");
        if (generator) {
            generator->submit({.color = source});
            std::this_thread::sleep_for(std::chrono::milliseconds(33));
            check(generator->submit({.color = source}).shouldGenerate, "pacing");
            check(isColour(*device, generator->generate(0.5f), 102, 153, 51, 6), "generated frame");
            check(!generator->generate(0.0f) && !generator->generate(1.0f), "phase outside (0, 1) is rejected");
        }

        auto glass = XIME::Graphics::Blur::createGlassEffect(*device, {.tintColor = {1, 0, 0, 1}, .noiseIntensity = 0.0f});
        Image blurred = glass ? glass->blur(source) : Image{};
        check(static_cast<bool>(blurred), "blur");
        Image target = device->createImage(64, 64, solidPixels(64, 64, 0, 0, 0));
        check(glass && glass->composite(blurred, target), "composite");
        check(!isColour(*device, target, 0, 0, 0, 8), "composite changes the target");
        check(glass && !glass->composite(blurred, blurred), "composite rejects source == target");
        device->destroyImage(target);
    }
    device->destroyImage(source);

    std::printf("%d failure(s)\n", failures);
    return failures == 0 ? 0 : 1;
}
