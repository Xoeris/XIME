#include <XIME/xime_files.h>
#include <XIME/Utilities/Files/Checksum.hpp>
#include <XIME/Utilities/Files/SplitMerge.hpp>
#include <XIME/Utilities/Files/ListExport.hpp>
#include <XIME/Utilities/Files/Crypto.hpp>

#include <cstring>
#include <string>
#include <vector>

extern "C" {

xime_status XIME_CALL xime_file_checksums(const char* path, size_t path_length,
                                          xime_file_checksums_result* out) noexcept {
    if (!path || path_length == 0 || !out) return XIME_ERROR_INVALID_ARGUMENT;
    std::memset(out, 0, sizeof(*out));
    XIME::Utilities::Files::FileChecksums res;
    if (!XIME::Utilities::Files::computeChecksums(std::string_view(path, path_length), res)) {
        return XIME_ERROR_BACKEND;
    }
    if (res.md5.size() != 32 || res.sha1.size() != 40 || res.sha256.size() != 64 || res.crc32.size() != 8) {
        return XIME_ERROR_BACKEND;
    }
    std::memcpy(out->md5, res.md5.data(), 33);
    std::memcpy(out->sha1, res.sha1.data(), 41);
    std::memcpy(out->sha256, res.sha256.data(), 65);
    std::memcpy(out->crc32, res.crc32.data(), 9);
    return XIME_OK;
}

xime_status XIME_CALL xime_file_split(const char* src_path, size_t src_length, uint64_t part_bytes,
                                      const char* out_dir, size_t out_dir_length,
                                      int32_t* out_parts) noexcept {
    if (!src_path || src_length == 0 || !out_dir || out_dir_length == 0 || part_bytes == 0 || !out_parts) {
        return XIME_ERROR_INVALID_ARGUMENT;
    }
    int32_t parts = 0;
    if (!XIME::Utilities::Files::splitFile(std::string_view(src_path, src_length), part_bytes,
                                           std::string_view(out_dir, out_dir_length), parts)) {
        return XIME_ERROR_BACKEND;
    }
    *out_parts = parts;
    return XIME_OK;
}

xime_status XIME_CALL xime_file_merge(const char* first_part_path, size_t first_length,
                                      const char* out_path, size_t out_length) noexcept {
    if (!first_part_path || first_length == 0 || !out_path || out_length == 0) {
        return XIME_ERROR_INVALID_ARGUMENT;
    }
    if (!XIME::Utilities::Files::mergeFiles(std::string_view(first_part_path, first_length),
                                            std::string_view(out_path, out_length))) {
        return XIME_ERROR_BACKEND;
    }
    return XIME_OK;
}

xime_status XIME_CALL xime_file_export_list(const char* const* paths, const size_t* path_lengths,
                                            size_t path_count, const char* out_path, size_t out_length,
                                            int32_t* out_count) noexcept {
    if (!out_path || out_length == 0 || !out_count || (path_count > 0 && (!paths || !path_lengths))) {
        return XIME_ERROR_INVALID_ARGUMENT;
    }
    std::vector<std::string> list;
    list.reserve(path_count);
    for (size_t i = 0; i < path_count; ++i) {
        if (paths[i] && path_lengths[i] > 0) list.emplace_back(paths[i], path_lengths[i]);
    }
    int32_t count = 0;
    if (!XIME::Utilities::Files::exportFileList(list, std::string_view(out_path, out_length), count)) {
        return XIME_ERROR_BACKEND;
    }
    *out_count = count;
    return XIME_OK;
}

xime_status XIME_CALL xime_file_encrypt(const char* src_path, size_t src_length,
                                        const char* dst_path, size_t dst_length,
                                        const char* password, size_t password_length) noexcept {
    if (!src_path || src_length == 0 || !dst_path || dst_length == 0 || !password || password_length == 0) {
        return XIME_ERROR_INVALID_ARGUMENT;
    }
    return XIME::Utilities::Files::encryptFile(
               std::string_view(src_path, src_length),
               std::string_view(dst_path, dst_length),
               std::string_view(password, password_length))
               ? XIME_OK
               : XIME_ERROR_BACKEND;
}

xime_status XIME_CALL xime_file_decrypt(const char* src_path, size_t src_length,
                                        const char* dst_path, size_t dst_length,
                                        const char* password, size_t password_length) noexcept {
    if (!src_path || src_length == 0 || !dst_path || dst_length == 0 || !password || password_length == 0) {
        return XIME_ERROR_INVALID_ARGUMENT;
    }
    return XIME::Utilities::Files::decryptFile(
               std::string_view(src_path, src_length),
               std::string_view(dst_path, dst_length),
               std::string_view(password, password_length))
               ? XIME_OK
               : XIME_ERROR_BACKEND;
}

}  // extern "C"
