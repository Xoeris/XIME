#include <cstdlib>
#include <XIME/Blur/StackBlur.hpp>

#include <algorithm>
#include <cstring>
#include <vector>

namespace XIME::Graphics::Blur {

    namespace {

        // sum / (radius + 1)^2, rounded down, without a division per channel. Exact for these ranges.
        struct Divider {
            std::uint64_t multiplier;
            explicit Divider(int radius) {
                std::uint64_t const d = static_cast<std::uint64_t>(radius + 1) * static_cast<std::uint64_t>(radius + 1);
                multiplier = ((std::uint64_t{1} << 48) + d - 1) / d;
            }
            std::uint8_t operator()(std::uint32_t sum) const {
                return static_cast<std::uint8_t>((sum * multiplier) >> 48);
            }
        };

        // One pass along `count` samples for `lanes` independent lines at once. Sample i of lane l is at
        // from[i * step + l]; results go to to[i * outStep + l]. The three running sums are the blur's value and the
        // samples about to enter and leave it, so the cost does not grow with the radius.
        void pass(std::uint8_t const* from, std::size_t step, std::uint8_t* to, std::size_t outStep, std::size_t count,
                  std::size_t lanes, int radius, std::vector<std::uint32_t>& sums) {
            sums.assign(lanes * 3, 0);
            std::uint32_t* const sum = sums.data();
            std::uint32_t* const in = sum + lanes;
            std::uint32_t* const out = in + lanes;
            auto const last = static_cast<std::ptrdiff_t>(count) - 1;
            auto line = [&](std::ptrdiff_t i) {
                return from + static_cast<std::size_t>(std::clamp<std::ptrdiff_t>(i, 0, last)) * step;
            };
            for (int i = -radius; i <= radius + 1; ++i) {
                std::uint8_t const* const p = line(i);
                auto const weight = static_cast<std::uint32_t>(std::max(0, radius + 1 - std::abs(i)));
                for (std::size_t l = 0; l < lanes; ++l) {
                    sum[l] += p[l] * weight;
                    if (i > 0) in[l] += p[l];
                    else out[l] += p[l];
                }
            }
            Divider const divide(radius);
            for (std::size_t i = 0; i < count; ++i) {
                auto const at = static_cast<std::ptrdiff_t>(i);
                std::uint8_t const* const next = line(at + 1);
                std::uint8_t const* const enter = line(at + radius + 2);
                std::uint8_t const* const leave = line(at - radius);
                std::uint8_t* const result = to + i * outStep;
                for (std::size_t l = 0; l < lanes; ++l) {
                    result[l] = divide(sum[l]);
                    sum[l] += in[l] - out[l];
                    in[l] += enter[l] - next[l];
                    out[l] += next[l] - leave[l];
                }
            }
        }

        // Blurs a tightly packed RGB image.
        void blurRgb(std::vector<std::uint8_t>& rgb, std::size_t width, std::size_t height, int radius) {
            thread_local std::vector<std::uint8_t> half;
            thread_local std::vector<std::uint32_t> sums;
            std::size_t const row = width * 3;
            half.resize(rgb.size());
            for (std::size_t y = 0; y < height; ++y)
                pass(rgb.data() + y * row, 3, half.data() + y * row, 3, width, 3, radius, sums);
            // All columns together, so memory is walked row by row.
            pass(half.data(), row, rgb.data(), row, height, row, radius, sums);
        }

        std::uint8_t unpremultiply(std::uint32_t c, std::uint32_t a) {
            return a == 0 ? 0 : static_cast<std::uint8_t>(std::min<std::uint32_t>(255, (c * 255 + a / 2) / a));
        }

        // Averages scale x scale blocks.
        void shrink(std::vector<std::uint8_t> const& from, std::size_t width, std::size_t height,
                    std::vector<std::uint8_t>& to, std::size_t smallWidth, std::size_t smallHeight) {
            to.resize(smallWidth * smallHeight * 3);
            for (std::size_t y = 0; y < smallHeight; ++y) {
                std::size_t const y0 = y * height / smallHeight, y1 = std::max(y0 + 1, (y + 1) * height / smallHeight);
                for (std::size_t x = 0; x < smallWidth; ++x) {
                    std::size_t const x0 = x * width / smallWidth, x1 = std::max(x0 + 1, (x + 1) * width / smallWidth);
                    std::uint32_t total[3] = {};
                    for (std::size_t v = y0; v < y1; ++v)
                        for (std::size_t u = x0; u < x1; ++u)
                            for (int c = 0; c < 3; ++c) total[c] += from[(v * width + u) * 3 + c];
                    auto const n = static_cast<std::uint32_t>((y1 - y0) * (x1 - x0));
                    for (int c = 0; c < 3; ++c)
                        to[(y * smallWidth + x) * 3 + c] = static_cast<std::uint8_t>((total[c] + n / 2) / n);
                }
            }
        }

        // Bilinear, sampling at pixel centres.
        void stretch(std::vector<std::uint8_t> const& from, std::size_t smallWidth, std::size_t smallHeight,
                     std::vector<std::uint8_t>& to, std::size_t width, std::size_t height) {
            auto place = [](std::size_t at, std::size_t size, std::size_t small) {
                auto const p = static_cast<std::int64_t>((2 * at + 1) * small * 128 / size) - 128; // in 1/256ths
                return static_cast<std::size_t>(std::clamp<std::int64_t>(p, 0, static_cast<std::int64_t>(small - 1) * 256));
            };
            for (std::size_t y = 0; y < height; ++y) {
                std::size_t const v = place(y, height, smallHeight);
                std::size_t const v0 = v / 256, v1 = std::min(v0 + 1, smallHeight - 1), fy = v % 256;
                for (std::size_t x = 0; x < width; ++x) {
                    std::size_t const u = place(x, width, smallWidth);
                    std::size_t const u0 = u / 256, u1 = std::min(u0 + 1, smallWidth - 1), fx = u % 256;
                    for (int c = 0; c < 3; ++c) {
                        std::size_t const top = from[(v0 * smallWidth + u0) * 3 + c] * (256 - fx)
                                              + from[(v0 * smallWidth + u1) * 3 + c] * fx;
                        std::size_t const bottom = from[(v1 * smallWidth + u0) * 3 + c] * (256 - fx)
                                                 + from[(v1 * smallWidth + u1) * 3 + c] * fx;
                        to[(y * width + x) * 3 + c] =
                            static_cast<std::uint8_t>((top * (256 - fy) + bottom * fy + 32768) >> 16);
                    }
                }
            }
        }

    } // namespace

    void stackBlur(std::uint8_t* pixels, std::size_t width, std::size_t height, std::size_t stride, int radius,
                   int scale) {
        if (!pixels || width == 0 || height == 0 || radius < 1) return;
        thread_local std::vector<std::uint8_t> rgb, small;
        rgb.resize(width * height * 3);
        for (std::size_t y = 0; y < height; ++y) {
            std::uint8_t const* p = pixels + y * stride;
            std::uint8_t* to = rgb.data() + y * width * 3;
            for (std::size_t x = 0; x < width; ++x, p += 4, to += 3) {
                if (p[3] == 255) {
                    to[0] = p[0];
                    to[1] = p[1];
                    to[2] = p[2];
                } else {
                    for (int c = 0; c < 3; ++c) to[c] = unpremultiply(p[c], p[3]);
                }
            }
        }
        if (scale <= 1) {
            blurRgb(rgb, width, height, radius);
        } else {
            std::size_t const factor = static_cast<std::size_t>(scale);
            std::size_t const w = std::max<std::size_t>(1, width / factor), h = std::max<std::size_t>(1, height / factor);
            shrink(rgb, width, height, small, w, h);
            blurRgb(small, w, h, radius);
            stretch(small, w, h, rgb, width, height);
        }
        for (std::size_t y = 0; y < height; ++y) {
            std::uint8_t* p = pixels + y * stride;
            std::uint8_t const* from = rgb.data() + y * width * 3;
            for (std::size_t x = 0; x < width; ++x, p += 4, from += 3) {
                std::uint32_t const a = p[3];
                for (int c = 0; c < 3; ++c)
                    p[c] = a == 255 ? from[c] : static_cast<std::uint8_t>((from[c] * a + 127) / 255);
            }
        }
    }

    std::uint64_t hashPixels(std::uint8_t const* pixels, std::size_t width, std::size_t height,
                             std::size_t stride) noexcept {
        std::uint64_t hash = 0xcbf29ce484222325u;
        if (!pixels) return hash;
        std::size_t const bytes = width * 4;
        for (std::size_t y = 0; y < height; ++y) {
            std::uint8_t const* p = pixels + y * stride;
            std::size_t x = 0;
            for (; x + 8 <= bytes; x += 8) {
                std::uint64_t word;
                std::memcpy(&word, p + x, 8);
                hash = (hash ^ word) * 0x100000001b3u;
                hash ^= hash >> 29;
            }
            for (; x < bytes; ++x) hash = (hash ^ p[x]) * 0x100000001b3u;
        }
        return hash;
    }

} // namespace XIME::Graphics::Blur
