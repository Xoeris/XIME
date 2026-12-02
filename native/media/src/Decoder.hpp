#pragma once

#include <cstddef>
#include <cstdint>
#include <memory>
#include <string>

namespace XIME::Media {

    /// A file read as interleaved float stereo. The player knows only this class. Decoder.cpp (miniaudio: WAV, FLAC,
    /// MP3) serves the desktop; DecoderAndroid.cpp uses the system's codecs.
    class Decoder {
    public:
        /// A rate of 0 keeps the file's own. On Android `path` may also be "fd:<n>", whose descriptor is taken over,
        /// or a URL; the rate is always the file's own there, so another one is refused.
        static std::unique_ptr<Decoder> open(std::string const& path, std::uint32_t rate, std::uint32_t channels);
        ~Decoder();

        /// Fewer frames than asked means the file ended, or cannot be read further.
        std::size_t read(float* out, std::size_t frames);
        bool seek(std::uint64_t frame);
        std::uint64_t length() const noexcept; // frames, 0 when unknown
        std::uint32_t rate() const noexcept;

    private:
        struct Impl;
        explicit Decoder(std::unique_ptr<Impl> impl);
        std::unique_ptr<Impl> m_impl;
    };

} // namespace XIME::Media
