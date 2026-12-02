/*
 * XIME blur C ABI: the CPU stack blur behind XIME's Glass and Crystal panels. Rules are in ABI.md.
 * The library does not depend on xime_core; xime.h only supplies the status codes and macros.
 */
#ifndef XIME_XIME_BLUR_H
#define XIME_XIME_BLUR_H

#include <XIME/xime.h>

#include <stddef.h>

#if defined(_WIN32)
#  if defined(XIME_BLUR_BUILD)
#    define XIME_BLUR_API __declspec(dllexport)
#  else
#    define XIME_BLUR_API __declspec(dllimport)
#  endif
#else
#  define XIME_BLUR_API __attribute__((visibility("default")))
#endif

#ifdef __cplusplus
extern "C" {
#endif

#define XIME_BLUR_MAX_RADIUS 254

/*
 * Blurs an RGBA 8888 image with premultiplied alpha, in place. Colour is blurred, each pixel keeps its alpha.
 * radius is 1 to XIME_BLUR_MAX_RADIUS. scale above 1 blurs a copy shrunk by that factor and stretches it back.
 * input_hash, if not NULL, receives a hash of the image as it was given, to tell whether anything changed.
 * Safe to call from several threads on different images.
 */
XIME_BLUR_API xime_status XIME_CALL xime_blur_rgba8888(void* pixels, uint32_t width, uint32_t height, size_t stride_bytes,
                                                       int32_t radius, int32_t scale, uint64_t* input_hash) XIME_NOEXCEPT;

#ifdef __cplusplus
}
#endif
#endif
