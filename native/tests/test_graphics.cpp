// Headless OpenGL ES check of NGPER, NGFG and Glass: each pass runs and produces plausible pixels.
#include <XIME/Graphics/NGFG/NGFG.hpp>
#include <XIME/Graphics/NGPER/NGPER.hpp>
#include <XIME/Shader/Blur/Glass.hpp>

#include "egl_context.h"

#include <chrono>
#include <cmath>
#include <cstdint>
#include <cstdio>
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

static GLuint upload(Pixels const& pixels, int w, int h) {
    GLuint t = 0;
    glGenTextures(1, &t);
    glBindTexture(GL_TEXTURE_2D, t);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels.data());
    return t;
}

static Pixels read(GLuint texture, int w, int h) {
    Pixels out(static_cast<size_t>(w) * h * 4);
    GLuint fbo = 0;
    glGenFramebuffers(1, &fbo);
    glBindFramebuffer(GL_FRAMEBUFFER, fbo);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_TEXTURE_2D, texture, 0);
    if (glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE)
        glReadPixels(0, 0, w, h, GL_RGBA, GL_UNSIGNED_BYTE, out.data());
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glDeleteFramebuffers(1, &fbo);
    return out;
}

static Pixels fill(int w, int h, std::function<std::uint8_t(int, int, int)> f) {
    Pixels p(static_cast<size_t>(w) * h * 4);
    for (int y = 0; y < h; ++y)
        for (int x = 0; x < w; ++x)
            for (int c = 0; c < 4; ++c) p[(y * w + x) * 4 + c] = c == 3 ? 255 : f(x, y, c);
    return p;
}

constexpr int kSize = 64;
static std::uint8_t const kColor[3] = {102, 153, 51};

// Every pixel within `tolerance` of the solid test colour.
static bool isSolid(GLuint texture, int w, int h, int tolerance = 6) {
    if (texture == 0) return false;
    Pixels p = read(texture, w, h);
    for (size_t i = 0; i < p.size(); i += 4)
        for (int c = 0; c < 3; ++c)
            if (std::abs(p[i + c] - kColor[c]) > tolerance) {
                std::printf("     pixel %zu = %d,%d,%d\n", i / 4, p[i], p[i + 1], p[i + 2]);
                return false;
            }
    return true;
}

// Horizontal centre of the brightness in an image.
static double centroidX(Pixels const& p, int w) {
    double sum = 0, weighted = 0;
    for (size_t i = 0; i < p.size(); i += 4) {
        double v = p[i];
        sum += v;
        weighted += v * static_cast<double>((i / 4) % w);
    }
    return sum > 0 ? weighted / sum : -1;
}

template <class Pass, class Run>
static void solidPass(char const* name, Pass& pass, Run run) {
    bool ready = pass.init();
    check(ready && isSolid(run(), kSize, kSize), name);
    check(glGetError() == GL_NO_ERROR, "  no GL error");
}

int main() {
    if (!initContext(kSize)) {
        std::puts("SKIP: no EGL OpenGL ES context");
        return 77;
    }
    std::printf("GL: %s | %s\n", glGetString(GL_RENDERER), glGetString(GL_VERSION));
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    GLuint const solid = upload(fill(kSize, kSize, [](int, int, int c) { return kColor[c]; }), kSize, kSize);
    GLuint const edge = upload(fill(kSize, kSize, [](int x, int, int) -> std::uint8_t { return x < kSize / 2 ? 0 : 255; }), kSize, kSize);
    GLuint const zeroMotion = upload(fill(kSize, kSize, [](int, int, int) -> std::uint8_t { return 128; }), kSize, kSize);

    {   // NGPER passes
        NGPER::Resolution::Downsampling down;
        check(down.init() && isSolid(down.processToSize(solid, kSize, kSize, 32, 32), 32, 32), "NGPER downsampling");
        NGPER::Resolution::Upscaling up;
        check(up.init() && isSolid(up.process(solid, kSize, kSize, 128, 128), 128, 128), "NGPER upscaling keeps colour");
        GLuint big = up.process(edge, kSize, kSize, 128, 128);
        Pixels p = read(big, 128, 128);
        check(p[(64 * 128 + 16) * 4] < 16 && p[(64 * 128 + 112) * 4] > 240, "NGPER upscaling keeps an edge");
        check(glGetError() == GL_NO_ERROR, "  no GL error");

        NGPER::Resolution::Reconstruction reconstruction;
        solidPass("NGPER reconstruction", reconstruction, [&] { return reconstruction.process(solid, kSize, kSize); });
        NGPER::Spatial::EdgeReconstruction edges;
        solidPass("NGPER edge reconstruction", edges, [&] { return edges.process(solid, kSize, kSize); });
        NGPER::Procedural::TextureReconstruction texture;
        solidPass("NGPER texture reconstruction", texture, [&] { return texture.process(solid, kSize, kSize); });
        NGPER::Procedural::GeometryReconstruction geometry;
        solidPass("NGPER geometry reconstruction", geometry, [&] { return geometry.process(solid, kSize, kSize); });
        NGPER::Procedural::DetailSynthesis detail;
        solidPass("NGPER detail synthesis", detail, [&] { return detail.process(solid, kSize, kSize); });

        NGPER::Spatial::ImageEnhancement enhance;
        bool ready = enhance.init({.sharpness = 0.0f, .localContrast = 0.0f, .vibrancy = 1.0f, .exposure = 1.0f});
        check(ready && isSolid(enhance.process(solid, kSize, kSize), kSize, kSize), "NGPER enhancement (neutral)");

        NGPER::Temporal::MotionEstimation motion;
        check(motion.init() && motion.process(solid, solid, kSize, kSize) != 0, "NGPER motion estimation runs");
        NGPER::Temporal::FrameAccumulation accumulation;
        bool a = accumulation.init();
        accumulation.process(solid, zeroMotion, kSize, kSize);
        check(a && isSolid(accumulation.process(solid, zeroMotion, kSize, kSize), kSize, kSize), "NGPER frame accumulation");

        NGPER::Core::Pipeline pipeline;
        bool b = pipeline.init();
        GLuint out = 0;
        for (int i = 0; i < 3; ++i) out = pipeline.process(solid, kSize, kSize, 128, 128);
        // The default presets sharpen and add vibrancy, so allow a wider tolerance.
        check(b && isSolid(out, 128, 128, 24), "NGPER full pipeline");
        check(glGetError() == GL_NO_ERROR, "  no GL error");
    }

    {   // NGFG: a bright square moving right; the generated frame should sit between the two real frames.
        auto square = [](int left) {
            return fill(kSize, kSize, [left](int x, int y, int) -> std::uint8_t {
                return x >= left && x < left + 16 && y >= 24 && y < 40 ? 255 : 0;
            });
        };
        GLuint const first = upload(square(16), kSize, kSize), second = upload(square(24), kSize, kSize);
        NGFG::FrameGeneration generation;
        check(generation.init(), "NGFG init");
        generation.submitFrame({.colorTexture = first, .width = kSize, .height = kSize});
        std::this_thread::sleep_for(std::chrono::milliseconds(33));
        auto decision = generation.submitFrame({.colorTexture = second, .width = kSize, .height = kSize});
        check(decision.shouldGenerate, "NGFG pacing asks for a frame at 30 fps");
        GLuint middle = generation.generateIntermediateFrame(0.5f);
        check(middle != 0, "NGFG generates a frame");
        if (middle != 0) {
            double x = centroidX(read(middle, kSize, kSize), kSize);
            std::printf("     centroid x: previous 23.5, generated %.2f, current 31.5\n", x);
            check(x > 23.5 && x < 31.5, "NGFG generated frame lies between its inputs");
        }
        generation.reset();
        generation.submitFrame({.colorTexture = solid, .width = kSize, .height = kSize});
        std::this_thread::sleep_for(std::chrono::milliseconds(33));
        generation.submitFrame({.colorTexture = solid, .width = kSize, .height = kSize});
        check(isSolid(generation.generateIntermediateFrame(0.5f), kSize, kSize), "NGFG static scene is unchanged");
        check(glGetError() == GL_NO_ERROR, "  no GL error");
    }

    {   // Glass blur
        XIME::Graphics::Blur::Glass glass;
        check(glass.init(), "Glass init");
        GLuint out = glass.process(edge, kSize, kSize);
        check(out != 0, "Glass blur runs");
        if (out != 0) {
            int w = glass.getOutputWidth(), h = glass.getOutputHeight();
            Pixels p = read(out, w, h);
            int middle = p[(h / 2 * w + w / 2) * 4];
            check(middle > 20 && middle < 235, "Glass blur softens a hard edge");
        }
        float const mvp[16] = {2.0f / kSize, 0, 0, 0, 0, 2.0f / kSize, 0, 0, 0, 0, 1, 0, -1, -1, 0, 1};
        glViewport(0, 0, kSize, kSize);
        glClear(GL_COLOR_BUFFER_BIT);
        glass.renderComposite(mvp, kSize, kSize);
        std::uint8_t pixel[4] = {};
        glReadPixels(kSize - 4, kSize / 2, 1, 1, GL_RGBA, GL_UNSIGNED_BYTE, pixel);
        check(pixel[0] > 128, "Glass composite draws with a caller matrix");
        glass.renderBackdrop(1.0f);
        check(glGetError() == GL_NO_ERROR, "  no GL error");
    }

    std::printf("%d failure(s)\n", failures);
    return failures == 0 ? 0 : 1;
}
