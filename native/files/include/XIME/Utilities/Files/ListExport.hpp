#pragma once

#include <cstdint>
#include <string>
#include <string_view>
#include <vector>

namespace XIME::Utilities::Files {

// Writes a UTF-8 tab-separated list (type\tsize\tmodified\tpath\n) matching Java FileTools.exportList.
bool exportFileList(const std::vector<std::string>& paths, std::string_view outPath, int32_t& outCount) noexcept;

}  // namespace XIME::Utilities::Files
