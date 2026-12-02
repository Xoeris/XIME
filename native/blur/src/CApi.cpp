#include <XIME/xime_blur.h>

#include <XIME/Blur/StackBlur.hpp>

#include <new>

extern "C" xime_status XIME_CALL xime_blur_rgba8888(void* pixels, uint32_t width, uint32_t height, size_t stride_bytes,
                                                    int32_t radius, int32_t scale, uint64_t* input_hash) noexcept {
    // 16384 keeps every size calculation far from overflowing.
    if (!pixels || width == 0 || height == 0 || width > 16384 || height > 16384 || stride_bytes < size_t{width} * 4
        || radius < 1 || radius > XIME_BLUR_MAX_RADIUS || scale < 1 || scale > 64)
        return XIME_ERROR_INVALID_ARGUMENT;
    auto* const bytes = static_cast<uint8_t*>(pixels);
    if (input_hash) *input_hash = XIME::Graphics::Blur::hashPixels(bytes, width, height, stride_bytes);
    try {
        XIME::Graphics::Blur::stackBlur(bytes, width, height, stride_bytes, radius, scale);
    } catch (std::bad_alloc const&) {
        return XIME_ERROR_OUT_OF_MEMORY;
    } catch (...) {
        return XIME_ERROR_BACKEND;
    }
    return XIME_OK;
}
