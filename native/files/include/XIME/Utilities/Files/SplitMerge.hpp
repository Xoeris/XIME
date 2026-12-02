#pragma once

#include <cstdint>
#include <string_view>

namespace XIME::Utilities::Files {

// Splits `srcPath` into `<name>.001`, `<name>.002`, ... inside `outDir` (max 999 parts).
// Sets `outParts` and returns true on success.
bool splitFile(std::string_view srcPath, uint64_t partBytes, std::string_view outDir, int32_t& outParts) noexcept;

// Joins `<base>.001`, `<base>.002`, ... into `outPath`. Fails and removes `outPath` if a gap exists.
bool mergeFiles(std::string_view firstPartPath, std::string_view outPath) noexcept;

}  // namespace XIME::Utilities::Files
