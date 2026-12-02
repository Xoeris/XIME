#pragma once

#include <cstddef>
#include <cstdint>

namespace XIME::Graphics::Blur {

    /// A stack blur (triangular weights, edges clamped) of the colour channels of an RGBA 8888 image with
    /// premultiplied alpha, in place. Each pixel keeps its alpha. With scale above 1 a shrunk copy is blurred and
    /// stretched back. Throws std::bad_alloc.
    void stackBlur(std::uint8_t* pixels, std::size_t width, std::size_t height, std::size_t stride, int radius,
                   int scale = 1);

    /// A quick hash of the image's pixels.
    std::uint64_t hashPixels(std::uint8_t const* pixels, std::size_t width, std::size_t height,
                             std::size_t stride) noexcept;

} // namespace XIME::Graphics::Blur

namespace XIME {

    namespace Blur = Graphics::Blur; // the name before the move; see Migration-Compatibility.md

} // namespace XIME
