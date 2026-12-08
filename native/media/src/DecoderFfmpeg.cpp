#include "Decoder.hpp"

extern "C" {
#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/opt.h>
#include <libswresample/swresample.h>
}

#include <algorithm>
#include <cmath>
#include <cstring>
#include <optional>
#include <vector>

namespace XIME::Media {

    namespace {
        // Decoded ahead of a seek target and thrown away, so the codec has settled when the target arrives (Opus asks
        // for 80 ms, MP3 and AAC borrow from earlier packets).
        constexpr std::int64_t kPreRollMs = 200;
    }

    struct Decoder::Impl {
        AVFormatContext* format = nullptr;
        AVCodecContext* codec = nullptr;
        SwrContext* resampler = nullptr;
        AVPacket* packet = av_packet_alloc();
        AVFrame* frame = av_frame_alloc();
        AVChannelLayout inLayout{};
        int inFormat = AV_SAMPLE_FMT_NONE;
        int inRate = 0;
        int stream = -1;
        std::uint32_t channels = 2;
        std::uint32_t rate = 0;
        std::uint64_t length = 0;
        std::int64_t origin = 0;        // timestamp of the file's first sample, in stream units
        std::int64_t firstCount = 0;    // samples in the file's first frame, at the decoder's rate
        std::vector<float> pending;     // converted, not yet read
        std::size_t used = 0;           // samples of `pending` already read
        std::int64_t skip = 0;          // frames to drop to arrive at a seek target
        bool align = false;             // the next frame's timestamp sets `skip`
        std::int64_t target = 0;
        bool draining = false;
        bool ended = false;

        ~Impl() {
            swr_free(&resampler);
            av_channel_layout_uninit(&inLayout);
            av_frame_free(&frame);
            av_packet_free(&packet);
            avcodec_free_context(&codec);
            avformat_close_input(&format);
        }

        // The next decoded frame into `frame`. False at the end of the file or when it cannot be read further.
        bool receive() {
            for (;;) {
                int const result = avcodec_receive_frame(codec, frame);
                if (result == 0) return true;
                if (result != AVERROR(EAGAIN) || draining) return false;
                if (av_read_frame(format, packet) < 0) {
                    draining = true;
                    avcodec_send_packet(codec, nullptr);
                    continue;
                }
                // A damaged packet is refused here; the ones after it still play.
                if (packet->stream_index == stream) avcodec_send_packet(codec, packet);
                av_packet_unref(packet);
            }
        }

        // Follows the format of the decoded audio, which can change inside a file (chained Ogg).
        bool configure() {
            if (resampler && frame->format == inFormat && frame->sample_rate == inRate &&
                av_channel_layout_compare(&frame->ch_layout, &inLayout) == 0)
                return true;
            if (frame->sample_rate <= 0 || frame->ch_layout.nb_channels <= 0) return false;
            if (rate == 0) rate = static_cast<std::uint32_t>(frame->sample_rate);
            swr_free(&resampler);
            if (av_channel_layout_copy(&inLayout, &frame->ch_layout) < 0) return false;
            inFormat = frame->format;
            inRate = frame->sample_rate;

            AVChannelLayout in{};
            // Some files only say how many channels they have.
            if (inLayout.order == AV_CHANNEL_ORDER_UNSPEC)
                av_channel_layout_default(&in, inLayout.nb_channels);
            else if (av_channel_layout_copy(&in, &inLayout) < 0)
                return false;
            AVChannelLayout out{};
            av_channel_layout_default(&out, static_cast<int>(channels));
            bool ok = swr_alloc_set_opts2(&resampler, &out, AV_SAMPLE_FMT_FLT, static_cast<int>(rate), &in,
                                          static_cast<AVSampleFormat>(inFormat), inRate, 0, nullptr) >= 0;
            // Mono plays at full level on every channel, not shared between them.
            if (ok && in.nb_channels == 1) {
                std::vector<double> const matrix(channels, 1.0);
                ok = swr_set_matrix(resampler, matrix.data(), 1) >= 0;
            }
            av_channel_layout_uninit(&in);
            av_channel_layout_uninit(&out);
            // Rate changes (44.1 kHz songs on a 48 kHz output) use SoX at very high quality (28-bit precision,
            // the ear can't tell it from the source). Falls back to FFmpeg's own resampler where soxr is missing.
            if (ok && inRate != static_cast<int>(rate)) {
                bool const soxr = av_opt_set_int(resampler, "resampler", SWR_ENGINE_SOXR, 0) >= 0 &&
                                  av_opt_set_double(resampler, "precision", 28.0, 0) >= 0;
                if (soxr && swr_init(resampler) >= 0) return true;
                av_opt_set_int(resampler, "resampler", SWR_ENGINE_SWR, 0);
                av_opt_set_int(resampler, "filter_size", 64, 0);
                av_opt_set_int(resampler, "phase_shift", 12, 0);
                av_opt_set_double(resampler, "cutoff", 0.97, 0);
            }
            if (ok && swr_init(resampler) >= 0) return true;
            swr_free(&resampler);
            return false;
        }

        // Converts `frame`, or with null the samples the resampler still holds, onto the end of `pending`.
        bool convert(AVFrame const* source) {
            if (!resampler) return false;
            int const count = source ? source->nb_samples : 0;
            int const room = swr_get_out_samples(resampler, count);
            if (room <= 0) return room == 0;
            std::size_t const before = pending.size();
            pending.resize(before + static_cast<std::size_t>(room) * channels);
            auto* out = reinterpret_cast<std::uint8_t*>(pending.data() + before);
            int const got = swr_convert(resampler, &out, room,
                                        source ? const_cast<std::uint8_t const**>(source->extended_data) : nullptr, count);
            pending.resize(before + static_cast<std::size_t>(std::max(got, 0)) * channels);
            return got >= 0;
        }

        // Where `frame`, the first one after a seek, starts in the file, in output frames (negative for priming audio).
        std::optional<std::int64_t> position() const {
            std::int64_t const at = frame->best_effort_timestamp;
            if (at == AV_NOPTS_VALUE) return std::nullopt;
            AVRational const base = format->streams[stream]->time_base;
            AVRational const samples{1, inRate};
            std::int64_t first = av_rescale_q(at - origin, base, samples);
            // WebM rounds timestamps to the millisecond. Opus frames all have one length, so the exact start is the
            // nearest one on the grid that begins after the file's first frame, which is shorter by the priming (and
            // starts the grid early when the priming comes back after a seek).
            std::int64_t const length = frame->nb_samples;
            if (codec->codec_id == AV_CODEC_ID_OPUS && av_q2d(base) * inRate > 1.5 && length > 0)
                first = at <= origin && length == firstCount
                            ? 0
                            : firstCount + std::llround(static_cast<double>(first - firstCount) / length) * length;
            return av_rescale_q(first, samples, {1, static_cast<int>(rate)});
        }

        // Adds more audio to the empty `pending`. False when there is none left.
        bool refill() {
            pending.clear();
            used = 0;
            while (pending.empty()) {
                if (ended) return false;
                if (!receive()) {
                    ended = true;
                    convert(nullptr);
                } else {
                    if (!configure()) return false;
                    if (align) {
                        align = false;
                        // Without a timestamp the frame is taken to be where the seek asked for.
                        if (auto const first = position())
                            skip = std::max<std::int64_t>(target - *first, 0);
                        else
                            skip = 0;
                    }
                    bool const converted = convert(frame);
                    av_frame_unref(frame);
                    if (!converted) return false;
                }
                if (skip > 0) {
                    auto const dropped = std::min<std::size_t>(static_cast<std::size_t>(skip), pending.size() / channels);
                    pending.erase(pending.begin(), pending.begin() + static_cast<std::ptrdiff_t>(dropped * channels));
                    skip -= static_cast<std::int64_t>(dropped);
                }
            }
            return true;
        }
    };

    Decoder::Decoder(std::unique_ptr<Impl> impl) : m_impl(std::move(impl)) {}
    Decoder::~Decoder() = default;

    std::unique_ptr<Decoder> Decoder::open(std::string const& path, std::uint32_t rate, std::uint32_t channels) {
        auto impl = std::make_unique<Impl>();
        impl->rate = rate;
        impl->channels = channels;
        if (!impl->packet || !impl->frame) return nullptr;

        // Local files only: the prefix keeps a name with a colon from being read as a protocol, and the list keeps a
        // playlist-like file from fetching anything else.
        AVDictionary* options = nullptr;
        av_dict_set(&options, "protocol_whitelist", "file", 0);
        int const opened = avformat_open_input(&impl->format, ("file:" + path).c_str(), nullptr, &options);
        av_dict_free(&options);
        if (opened < 0 || avformat_find_stream_info(impl->format, nullptr) < 0) return nullptr;

        AVCodec const* codec = nullptr;
        impl->stream = av_find_best_stream(impl->format, AVMEDIA_TYPE_AUDIO, -1, -1, &codec, 0);
        if (impl->stream < 0 || !codec) return nullptr;
        for (unsigned i = 0; i < impl->format->nb_streams; ++i) // cover art and video
            if (static_cast<int>(i) != impl->stream) impl->format->streams[i]->discard = AVDISCARD_ALL;
        AVStream const* stream = impl->format->streams[impl->stream];

        impl->codec = avcodec_alloc_context3(codec);
        if (!impl->codec || avcodec_parameters_to_context(impl->codec, stream->codecpar) < 0) return nullptr;
        impl->codec->pkt_timebase = stream->time_base;
        if (avcodec_open2(impl->codec, codec, nullptr) < 0) return nullptr;

        // The first frame says what the codec really produces, and where the file's timeline starts.
        if (!impl->receive() || !impl->configure()) return nullptr;
        if (impl->frame->best_effort_timestamp != AV_NOPTS_VALUE) impl->origin = impl->frame->best_effort_timestamp;
        impl->firstCount = impl->frame->nb_samples;
        bool const converted = impl->convert(impl->frame);
        av_frame_unref(impl->frame);
        if (!converted) return nullptr;

        AVRational const frames{1, static_cast<int>(impl->rate)};
        std::int64_t length = 0;
        if (stream->duration != AV_NOPTS_VALUE)
            length = av_rescale_q(stream->duration, stream->time_base, frames);
        else if (impl->format->duration != AV_NOPTS_VALUE)
            length = av_rescale_q(impl->format->duration, AV_TIME_BASE_Q, frames);
        impl->length = static_cast<std::uint64_t>(std::max<std::int64_t>(length, 0));
        return std::unique_ptr<Decoder>(new Decoder(std::move(impl)));
    }

    std::size_t Decoder::read(float* out, std::size_t frames) {
        Impl& d = *m_impl;
        std::size_t total = 0;
        while (total < frames) {
            if (d.used == d.pending.size() && !d.refill()) break;
            std::size_t const count = std::min(frames - total, (d.pending.size() - d.used) / d.channels);
            std::memcpy(out + total * d.channels, d.pending.data() + d.used, count * d.channels * sizeof(float));
            d.used += count * d.channels;
            total += count;
        }
        return total;
    }

    bool Decoder::seek(std::uint64_t frame) {
        Impl& d = *m_impl;
        AVRational const base = d.format->streams[d.stream]->time_base;
        AVRational const frames{1, static_cast<int>(d.rate)};
        auto const target = static_cast<std::int64_t>(frame);
        std::int64_t const preRoll = kPreRollMs * d.rate / 1000;
        // May lie before the first sample: the packets that prime the codec are there.
        std::int64_t const from = d.origin + av_rescale_q(target - preRoll, frames, base);
        // Some formats (MP3) refuse a time before the start.
        if (av_seek_frame(d.format, d.stream, from, AVSEEK_FLAG_BACKWARD) < 0 &&
            (from >= d.origin || av_seek_frame(d.format, d.stream, d.origin, AVSEEK_FLAG_BACKWARD) < 0))
            return false;
        avcodec_flush_buffers(d.codec);
        swr_free(&d.resampler); // rebuilt from the next frame, without the old position's samples
        d.pending.clear();
        d.used = 0;
        d.draining = d.ended = false;
        d.target = target;
        d.skip = target;
        d.align = true;
        return true;
    }

    std::uint64_t Decoder::length() const noexcept { return m_impl->length; }

    std::uint32_t Decoder::rate() const noexcept { return m_impl->rate; }

} // namespace XIME::Media
