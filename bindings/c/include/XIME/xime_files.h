/*
 * XIME files C ABI: cross-platform file utilities (checksums, etc.). Rules are in ABI.md.
 * Does not depend on xime_core; xime.h supplies status codes and calling conventions.
 */
#ifndef XIME_XIME_FILES_H
#define XIME_XIME_FILES_H

#include <XIME/xime.h>
#include <stddef.h>

#if defined(_WIN32)
#  if defined(XIME_FILES_BUILD)
#    define XIME_FILES_API __declspec(dllexport)
#  else
#    define XIME_FILES_API __declspec(dllimport)
#  endif
#else
#  define XIME_FILES_API __attribute__((visibility("default")))
#endif

#ifdef __cplusplus
extern "C" {
#endif

typedef struct xime_file_checksums_result {
    char md5[33];     /* 32 lowercase hex chars + NUL */
    char sha1[41];    /* 40 lowercase hex chars + NUL */
    char sha256[65];  /* 64 lowercase hex chars + NUL */
    char crc32[9];    /* 8 lowercase hex chars + NUL */
} xime_file_checksums_result;

/*
 * Computes MD5, SHA-1, SHA-256 and CRC32 in a single pass over the UTF-8 file path.
 * Returns XIME_OK on success, XIME_ERROR_INVALID_ARGUMENT on bad arguments, or XIME_ERROR_BACKEND on I/O failure.
 */
XIME_FILES_API xime_status XIME_CALL xime_file_checksums(const char* path, size_t path_length,
                                                         xime_file_checksums_result* out) XIME_NOEXCEPT;

XIME_FILES_API xime_status XIME_CALL xime_file_split(const char* src_path, size_t src_length, uint64_t part_bytes,
                                                     const char* out_dir, size_t out_dir_length,
                                                     int32_t* out_parts) XIME_NOEXCEPT;

XIME_FILES_API xime_status XIME_CALL xime_file_merge(const char* first_part_path, size_t first_length,
                                                     const char* out_path, size_t out_length) XIME_NOEXCEPT;

XIME_FILES_API xime_status XIME_CALL xime_file_export_list(const char* const* paths, const size_t* path_lengths,
                                                           size_t path_count, const char* out_path, size_t out_length,
                                                           int32_t* out_count) XIME_NOEXCEPT;

XIME_FILES_API xime_status XIME_CALL xime_file_encrypt(const char* src_path, size_t src_length,
                                                       const char* dst_path, size_t dst_length,
                                                       const char* password, size_t password_length) XIME_NOEXCEPT;

XIME_FILES_API xime_status XIME_CALL xime_file_decrypt(const char* src_path, size_t src_length,
                                                       const char* dst_path, size_t dst_length,
                                                       const char* password, size_t password_length) XIME_NOEXCEPT;

#ifdef __cplusplus
}
#endif
#endif
