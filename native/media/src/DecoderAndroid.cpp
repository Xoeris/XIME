// Decoding with the system's extractors and codecs, so the formats are the ones the device plays.
#include "Decoder.hpp"

#include <media/NdkMediaCodec.h>
#include <media/NdkMediaExtractor.h>

#include <fcntl.h>
#include <sys/stat.h>
#include <unistd.h>

#include <algorithm>
#include <cstdlib>
#include <cstring>
#include <vector>

namespace XIME::Media {

    namespace {
        constexpr std::int64_t kWaitUs = 5000;
        constexpr int kStallLimit = 400; // about two seconds without any output: give the file up
        constexpr std::int32_t kFloatPcm = 4; // AudioFormat.ENCODING_PCM_FLOAT
        // A flushed codec's first output does not match its timestamps (it trims or swallows samples), so a seek
        // starts this far before the target and lets it settle.
        constexpr std::int64_t kPrerollUs = 500'000;
    }

    struct Decoder::Impl {
        AMediaExtractor* extractor = nullptr;
        AMediaCodec* codec = nullptr;
        int fd = -1;
        std::uint32_t rate = 0;
        std::uint32_t sourceChannels = 0;
        std::uint32_t channels = 2;
        bool isFloat = false;
        std::uint64_t length = 0;
        std::int64_t durationUs = 0;

        std::vector<float> pending; // decoded, not yet read
        std::size_t taken = 0;
        std::int64_t skipTo = -1;   // frames before this one are dropped, after a seek
        bool inputDone = false;
        bool outputDone = false;

        ~Impl() {
            if (codec) {
                AMediaCodec_stop(codec);
                AMediaCodec_delete(codec);
            }
            if (extractor) AMediaExtractor_delete(extractor);
            if (fd >= 0) ::close(fd);
        }

        void readFormat() {
            AMediaFormat* format = AMediaCodec_getOutputFormat(codec);
            std::int32_t value = 0;
            if (AMediaFormat_getInt32(format, AMEDIAFORMAT_KEY_SAMPLE_RATE, &value) && value > 0) rate = value;
            if (AMediaFormat_getInt32(format, AMEDIAFORMAT_KEY_CHANNEL_COUNT, &value) && value > 0) sourceChannels = value;
            isFloat = AMediaFormat_getInt32(format, "pcm-encoding", &value) && value == kFloatPcm;
            AMediaFormat_delete(format);
        }

        // One step of the codec. True if it added audio to `pending`.
        bool step() {
            if (!inputDone) {
                ssize_t const in = AMediaCodec_dequeueInputBuffer(codec, 0);
                if (in >= 0) {
                    std::size_t capacity = 0;
                    std::uint8_t* buffer = AMediaCodec_getInputBuffer(codec, in, &capacity);
                    ssize_t const size = buffer ? AMediaExtractor_readSampleData(extractor, buffer, capacity) : -1;
                    if (size < 0) {
                        AMediaCodec_queueInputBuffer(codec, in, 0, 0, 0, AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM);
                        inputDone = true;
                    } else {
                        AMediaCodec_queueInputBuffer(codec, in, 0, size, AMediaExtractor_getSampleTime(extractor), 0);
                        AMediaExtractor_advance(extractor);
                    }
                }
            }

            AMediaCodecBufferInfo info;
            ssize_t const out = AMediaCodec_dequeueOutputBuffer(codec, &info, kWaitUs);
            if (out == AMEDIACODEC_INFO_OUTPUT_FORMAT_CHANGED) {
                readFormat();
                return false;
            }
            if (out == AMEDIACODEC_INFO_TRY_AGAIN_LATER || out == AMEDIACODEC_INFO_OUTPUT_BUFFERS_CHANGED) return false;
            if (out < 0) {
                outputDone = true;
                return false;
            }
            if (info.flags & AMEDIACODEC_BUFFER_FLAG_END_OF_STREAM) outputDone = true;

            std::size_t capacity = 0;
            std::uint8_t const* data = AMediaCodec_getOutputBuffer(codec, out, &capacity);
            std::size_t const width = isFloat ? 4 : 2;
            std::size_t frames = data && sourceChannels ? static_cast<std::size_t>(info.size) / (width * sourceChannels) : 0;
            std::size_t first = 0;
            if (skipTo >= 0 && frames > 0) {
                // Timestamps are whole microseconds, so round back to the frame they were made from.
                std::int64_t const at = (info.presentationTimeUs * static_cast<std::int64_t>(rate) + 500'000) / 1'000'000;
                first = static_cast<std::size_t>(std::clamp<std::int64_t>(skipTo - at, 0, static_cast<std::int64_t>(frames)));
                if (first < frames) skipTo = -1;
            }
            for (std::size_t f = first; f < frames; ++f) {
                auto sample = [&](std::size_t c) {
                    std::uint8_t const* p = data + info.offset + (f * sourceChannels + c) * width;
                    if (isFloat) {
                        float v;
                        std::memcpy(&v, p, 4);
                        return v;
                    }
                    std::int16_t v;
                    std::memcpy(&v, p, 2);
                    return v / 32768.0f;
                };
                float left = sample(0);
                float right = sourceChannels > 1 ? sample(1) : left;
                if (sourceChannels > 2) { // the centre goes to both sides; surrounds are left out
                    float const centre = sample(2) * 0.7071f;
                    left = (left + centre) / 1.7071f;
                    right = (right + centre) / 1.7071f;
                }
                pending.push_back(left);
                if (channels > 1) pending.push_back(right);
            }
            AMediaCodec_releaseOutputBuffer(codec, out, false);
            return first < frames;
        }

        // Decodes until there is audio or the file is finished.
        void fill() {
            pending.clear();
            taken = 0;
            for (int idle = 0; pending.empty() && !outputDone && idle < kStallLimit; ++idle) {
                if (step()) return;
            }
            if (pending.empty()) outputDone = true;
        }
    };

    Decoder::Decoder(std::unique_ptr<Impl> impl) : m_impl(std::move(impl)) {}

    Decoder::~Decoder() = default;

    std::unique_ptr<Decoder> Decoder::open(std::string const& path, std::uint32_t rate, std::uint32_t channels) {
        auto impl = std::make_unique<Impl>();
        impl->channels = channels;
        if (path.rfind("fd:", 0) == 0) impl->fd = std::atoi(path.c_str() + 3);
        else if (path.find("://") == std::string::npos) impl->fd = ::open(path.c_str(), O_RDONLY | O_CLOEXEC);

        impl->extractor = AMediaExtractor_new();
        if (!impl->extractor) return nullptr;
        media_status_t status = AMEDIA_ERROR_UNKNOWN;
        if (impl->fd >= 0) {
            struct stat info{};
            if (::fstat(impl->fd, &info) != 0 || info.st_size <= 0) return nullptr;
            status = AMediaExtractor_setDataSourceFd(impl->extractor, impl->fd, 0, info.st_size);
        } else if (path.find("://") != std::string::npos) {
            status = AMediaExtractor_setDataSource(impl->extractor, path.c_str());
        }
        if (status != AMEDIA_OK) return nullptr;

        std::size_t const tracks = AMediaExtractor_getTrackCount(impl->extractor);
        for (std::size_t i = 0; i < tracks && !impl->codec; ++i) {
            AMediaFormat* format = AMediaExtractor_getTrackFormat(impl->extractor, i);
            char const* mime = nullptr;
            if (AMediaFormat_getString(format, AMEDIAFORMAT_KEY_MIME, &mime) && std::strncmp(mime, "audio/", 6) == 0) {
                std::int32_t value = 0;
                if (AMediaFormat_getInt32(format, AMEDIAFORMAT_KEY_SAMPLE_RATE, &value) && value > 0) impl->rate = value;
                if (AMediaFormat_getInt32(format, AMEDIAFORMAT_KEY_CHANNEL_COUNT, &value) && value > 0)
                    impl->sourceChannels = value;
                AMediaFormat_getInt64(format, AMEDIAFORMAT_KEY_DURATION, &impl->durationUs);
                AMediaCodec* codec = AMediaCodec_createDecoderByType(mime);
                if (codec && AMediaExtractor_selectTrack(impl->extractor, i) == AMEDIA_OK
                    && AMediaCodec_configure(codec, format, nullptr, nullptr, 0) == AMEDIA_OK
                    && AMediaCodec_start(codec) == AMEDIA_OK) {
                    impl->codec = codec;
                } else if (codec) {
                    AMediaCodec_delete(codec);
                }
            }
            AMediaFormat_delete(format);
        }
        if (!impl->codec) return nullptr;

        // The codec may report another rate than the container did (HE-AAC), so decode a first piece before asking.
        impl->fill();
        if (impl->pending.empty() || impl->rate == 0 || (rate != 0 && rate != impl->rate)) return nullptr;
        impl->length = static_cast<std::uint64_t>(std::max<std::int64_t>(impl->durationUs, 0)) * impl->rate / 1'000'000;
        return std::unique_ptr<Decoder>(new Decoder(std::move(impl)));
    }

    std::size_t Decoder::read(float* out, std::size_t frames) {
        Impl& d = *m_impl;
        std::size_t total = 0;
        while (total < frames) {
            if (d.taken == d.pending.size()) {
                if (d.outputDone) break;
                d.fill();
                continue;
            }
            std::size_t const count = std::min(frames - total, (d.pending.size() - d.taken) / d.channels);
            std::copy_n(d.pending.data() + d.taken, count * d.channels, out + total * d.channels);
            d.taken += count * d.channels;
            total += count;
        }
        return total;
    }

    bool Decoder::seek(std::uint64_t frame) {
        Impl& d = *m_impl;
        auto const us = static_cast<std::int64_t>(frame * 1'000'000 / d.rate);
        std::int64_t const from = std::max<std::int64_t>(us - kPrerollUs, 0);
        if (AMediaExtractor_seekTo(d.extractor, from, AMEDIAEXTRACTOR_SEEK_PREVIOUS_SYNC) != AMEDIA_OK) return false;
        if (AMediaCodec_flush(d.codec) != AMEDIA_OK) return false;
        d.pending.clear();
        d.taken = 0;
        d.inputDone = false;
        d.outputDone = false;
        d.skipTo = static_cast<std::int64_t>(frame);
        return true;
    }

    std::uint64_t Decoder::length() const noexcept { return m_impl->length; }

    std::uint32_t Decoder::rate() const noexcept { return m_impl->rate; }

} // namespace XIME::Media
