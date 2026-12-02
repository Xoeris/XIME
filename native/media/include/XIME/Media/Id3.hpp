#pragma once

#include <optional>
#include <string>
#include <string_view>

namespace XIME::Media::Id3 {

    /**
     * The text of the first unsynchronised-lyrics (USLT) frame of the file's ID3v2.3 or 2.4 tag, trimmed. No value if
     * the file cannot be read or holds none. `path` is UTF-8.
     */
    std::optional<std::u16string> lyrics(std::string_view path);

} // namespace XIME::Media::Id3
