#include "Decoder.hpp"

#include "miniaudio_config.h"

#ifdef _WIN32
#  include <filesystem>
#endif

namespace XIME::Media {

    struct Decoder::Impl {
        ma_decoder decoder;
        std::uint64_t length = 0;
    };

    Decoder::Decoder(std::unique_ptr<Impl> impl) : m_impl(std::move(impl)) {}

    Decoder::~Decoder() { ma_decoder_uninit(&m_impl->decoder); }

    std::unique_ptr<Decoder> Decoder::open(std::string const& path, std::uint32_t rate, std::uint32_t channels) {
        auto impl = std::make_unique<Impl>();
        ma_decoder_config const config = ma_decoder_config_init(ma_format_f32, channels, rate);
#ifdef _WIN32
        auto const wide = std::filesystem::path(std::u8string(path.begin(), path.end())).wstring();
        ma_result const result = ma_decoder_init_file_w(wide.c_str(), &config, &impl->decoder);
#else
        ma_result const result = ma_decoder_init_file(path.c_str(), &config, &impl->decoder);
#endif
        if (result != MA_SUCCESS) return nullptr;
        ma_uint64 length = 0;
        if (ma_decoder_get_length_in_pcm_frames(&impl->decoder, &length) == MA_SUCCESS) impl->length = length;
        return std::unique_ptr<Decoder>(new Decoder(std::move(impl)));
    }

    std::size_t Decoder::read(float* out, std::size_t frames) {
        std::size_t total = 0;
        while (total < frames) {
            ma_uint64 got = 0;
            ma_result const result = ma_decoder_read_pcm_frames(
                &m_impl->decoder, out + total * m_impl->decoder.outputChannels, frames - total, &got);
            total += static_cast<std::size_t>(got);
            if (result != MA_SUCCESS || got == 0) break;
        }
        return total;
    }

    bool Decoder::seek(std::uint64_t frame) {
        return ma_decoder_seek_to_pcm_frame(&m_impl->decoder, frame) == MA_SUCCESS;
    }

    std::uint64_t Decoder::length() const noexcept { return m_impl->length; }

    std::uint32_t Decoder::rate() const noexcept { return m_impl->decoder.outputSampleRate; }

} // namespace XIME::Media
