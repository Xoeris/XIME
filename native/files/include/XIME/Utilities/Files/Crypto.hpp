#pragma once

#include <string_view>

namespace XIME::Utilities::Files {

// Compatible with Java FileTools.encrypt/decrypt (XENC1 + 16B salt + 4B nonce prefix +
// 1 MiB AES-256-GCM chunks, PBKDF2-HMAC-SHA256 210k iterations, last-chunk AAD).
bool encryptFile(std::string_view srcPath, std::string_view dstPath, std::string_view password) noexcept;
bool decryptFile(std::string_view srcPath, std::string_view dstPath, std::string_view password) noexcept;

}  // namespace XIME::Utilities::Files
