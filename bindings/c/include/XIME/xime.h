/* XIME core C ABI. Rules are in ABI.md. Usable from C11 and C++. */
#ifndef XIME_XIME_H
#define XIME_XIME_H

#include <stdint.h>

#if defined(_WIN32)
#  if defined(XIME_CORE_BUILD)
#    define XIME_API __declspec(dllexport)
#  else
#    define XIME_API __declspec(dllimport)
#  endif
#  define XIME_CALL __cdecl
#else
#  define XIME_API __attribute__((visibility("default")))
#  define XIME_CALL
#endif

#ifdef __cplusplus
extern "C" {
#define XIME_NOEXCEPT noexcept
#else
#define XIME_NOEXCEPT
#endif

#define XIME_ABI_VERSION_MAJOR 0u
#define XIME_ABI_VERSION_MINOR 2u
#define XIME_ABI_VERSION ((XIME_ABI_VERSION_MAJOR << 16) | XIME_ABI_VERSION_MINOR)

/* Fixed width: enum size is compiler-dependent. */
typedef int32_t xime_status;
#define XIME_OK 0
#define XIME_ERROR_INVALID_ARGUMENT 1
#define XIME_ERROR_OUT_OF_MEMORY 2
#define XIME_ERROR_ABI_MISMATCH 3
#define XIME_ERROR_UNSUPPORTED 4 /* since 0.2 */
#define XIME_ERROR_BACKEND 5     /* since 0.2: the graphics or platform backend failed */
#define XIME_ERROR_NOT_READY 6   /* since 0.2 */

typedef struct xime_context xime_context;

/* ABI version of the loaded library, encoded like XIME_ABI_VERSION. */
XIME_API uint32_t XIME_CALL xime_abi_version(void) XIME_NOEXCEPT;
/* Static strings; never free them. */
XIME_API const char* XIME_CALL xime_version_string(void) XIME_NOEXCEPT;
XIME_API const char* XIME_CALL xime_status_string(xime_status status) XIME_NOEXCEPT;

/* Pass XIME_ABI_VERSION. On failure *out_context is set to NULL. */
XIME_API xime_status XIME_CALL xime_context_create(uint32_t abi_version, xime_context** out_context) XIME_NOEXCEPT;
/* NULL is allowed. */
XIME_API void XIME_CALL xime_context_destroy(xime_context* context) XIME_NOEXCEPT;

#ifdef __cplusplus
}
#endif
#endif
