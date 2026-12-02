#pragma once

#include <string>
#include <string_view>

namespace XIME::Utilities::Files {

struct FileChecksums {
    std::string md5;     // 32 lowercase hex chars
    std::string sha1;    // 40 lowercase hex chars
    std::string sha256;  // 64 lowercase hex chars
    std::string crc32;   // 8 lowercase hex chars
};

// Computes MD5, SHA-1, SHA-256 and CRC32 in a single 64 KiB streaming pass.
// Returns false if the file cannot be opened or read.
bool computeChecksums(std::string_view path, FileChecksums& out) noexcept;

}  // namespace XIME::Utilities::Files
