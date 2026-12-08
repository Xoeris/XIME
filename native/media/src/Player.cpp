#include <XIME/Media/Player.hpp>

#include "Decoder.hpp"

#include <algorithm>
#include <chrono>
#include <cmath>

namespace XIME::Media {

    namespace {
        constexpr int kFrameBits = 40; // 2^40 frames is eight months at 48 kHz
        constexpr std::uint64_t kFrameMask = (std::uint64_t{1} << kFrameBits) - 1;
        constexpr std::uint32_t kSerialMask = (1u << (64 - kFrameBits)) - 1;

        // Untouched up to 0.9 (bit-exact for normal volumes); above it, rounds smoothly into 1.0 instead of the
        // hard clipping that turned loud passages harsh when the volume went over 100 %.
        inline float softLimit(float x) noexcept {
            constexpr float knee = 0.9f;
            float const a = std::fabs(x);
            if (a <= knee) return x;
            float const y = knee + (1.0f - knee) * std::tanh((a - knee) / (1.0f - knee));
            return x < 0.0f ? -y : y;
        }
    }

    Player::Player(std::uint32_t sampleRate) : m_rate(sampleRate), m_blocks(kBlocks) {}

    Player::~Player() {
        {
            std::lock_guard lock(m_mutex);
            m_quit = true;
        }
        m_wake.notify_all();
        if (m_thread.joinable()) m_thread.join();
    }

    void Player::publish(std::uint32_t serial, std::uint64_t frame) noexcept {
        m_heard.store((std::uint64_t{serial & kSerialMask} << kFrameBits) | (frame & kFrameMask),
                      std::memory_order_release);
    }

    std::size_t Player::heardIndex() const {
        auto const serial = static_cast<std::uint32_t>(m_heard.load(std::memory_order_acquire) >> kFrameBits);
        for (std::size_t i = 0; i < m_tracks.size(); ++i) {
            if ((m_tracks[i].serial & kSerialMask) == serial) return i;
        }
        return 0;
    }

    // render() may have reached the end just before a next track was named.
    bool Player::endedLocked() const {
        return m_ended.load() && !m_tracks.empty() && heardIndex() + 1 == m_tracks.size();
    }

    // Throws away the decoded audio and continues from `frame` of track `index`, which becomes the first track.
    void Player::seekLocked(std::size_t index, std::uint64_t frame) {
        m_tracks.erase(m_tracks.begin(), m_tracks.begin() + static_cast<std::ptrdiff_t>(index));
        Track& track = m_tracks.front();
        if (auto const length = track.decoder->length(); length > 0) frame = std::min(frame, length);
        // A decoder that cannot seek there is left at its end, so playback moves on instead of repeating.
        track.done = !track.decoder->seek(frame);
        track.cursor = frame;
        m_decoding = 0;
        track.fadeFrom = track.fadeTo = 0;
        flush();
        publish(track.serial, frame);
        m_ended.store(false);
    }

    void Player::flush() {
        m_endQueued = false;
        m_fading = false;
        m_flushed = m_write.load(std::memory_order_relaxed);
        m_epoch.fetch_add(1, std::memory_order_release);
    }

    void Player::dropAfterHeard() {
        std::size_t const heard = heardIndex();
        // Audio of a later track may already be buffered: decode again from where the listener is.
        if (m_decoding > heard || m_fading) {
            auto const frame = m_heard.load(std::memory_order_acquire) & kFrameMask;
            seekLocked(heard, frame);
            m_tracks.erase(m_tracks.begin() + 1, m_tracks.end());
        } else {
            m_tracks.erase(m_tracks.begin() + static_cast<std::ptrdiff_t>(heard) + 1, m_tracks.end());
        }
    }

    bool Player::load(std::string const& path, std::uint64_t id) {
        auto decoder = Decoder::open(path, m_rate, kChannels);
        if (!decoder) return false;
        {
            std::lock_guard lock(m_mutex);
            m_tracks.clear();
            m_tracks.push_back({++m_serial, id, std::move(decoder)});
            m_decoding = 0;
            flush();
            m_loaded.store(m_epoch.load(std::memory_order_relaxed), std::memory_order_release);
            publish(m_serial, 0);
            m_ended.store(false);
        }
        m_wake.notify_all();
        return true;
    }

    bool Player::setNext(std::string const& path, std::uint64_t id) {
        auto decoder = Decoder::open(path, m_rate, kChannels);
        if (!decoder) return false;
        {
            std::lock_guard lock(m_mutex);
            if (m_tracks.empty()) return false;
            dropAfterHeard();
            m_tracks.push_back({++m_serial, id, std::move(decoder)});
            m_endQueued = false;
        }
        m_wake.notify_all();
        return true;
    }

    void Player::clearNext() {
        {
            std::lock_guard lock(m_mutex);
            if (m_tracks.empty()) return;
            dropAfterHeard();
        }
        m_wake.notify_all();
    }

    void Player::play() {
        {
            std::lock_guard lock(m_mutex);
            if (endedLocked()) seekLocked(heardIndex(), 0);
            m_playing.store(true);
        }
        m_wake.notify_all();
    }

    void Player::pause() { m_playing.store(false); }

    void Player::stop() {
        std::lock_guard lock(m_mutex);
        m_playing.store(false);
        m_tracks.clear();
        m_decoding = 0;
        flush();
        publish(0, 0);
        m_ended.store(false);
    }

    void Player::seek(std::int64_t positionMs) {
        {
            std::lock_guard lock(m_mutex);
            if (m_tracks.empty()) return;
            auto const ms = static_cast<std::uint64_t>(std::clamp<std::int64_t>(positionMs, 0, 1'000'000'000));
            std::size_t const heard = heardIndex();
            seekLocked(heard, ms * m_tracks[heard].decoder->rate() / 1000);
        }
        m_wake.notify_all();
    }

    void Player::setFade(std::int64_t milliseconds) noexcept {
        m_fadeMs.store(std::clamp<std::int64_t>(milliseconds, 0, 60'000));
    }

    void Player::setCrossfade(std::int64_t milliseconds) {
        std::lock_guard lock(m_mutex);
        m_crossfadeMs = std::clamp<std::int64_t>(milliseconds, 0, 60'000);
    }

    void Player::setNormalization(bool enabled, float targetLoudness) noexcept {
        m_loudness.store(std::clamp(targetLoudness, 0.0f, 2.0f));
        m_normalize.store(enabled);
    }

    void Player::setResonance(bool enabled, int level) noexcept {
        m_resonance.store(enabled ? std::clamp(level, 0, 100) : 0);
    }

    void Player::setVolume(float volume) noexcept {
        if (volume == volume) m_volume.store(std::clamp(volume, 0.0f, 8.0f)); // not NaN
    }

    std::uint64_t Player::crossfadeFrames(std::size_t index) const {
        if (index + 1 >= m_tracks.size()) return 0;
        Decoder const& from = *m_tracks[index].decoder;
        if (from.rate() != m_tracks[index + 1].decoder->rate() || from.length() == 0) return 0;
        return static_cast<std::uint64_t>(m_crossfadeMs) * from.rate() / 1000;
    }

    bool Player::crossfadeToNext() {
        {
            std::lock_guard lock(m_mutex);
            if (m_tracks.empty() || m_ended.load()) return false;
            std::size_t const heard = heardIndex();
            std::uint64_t const span = crossfadeFrames(heard);
            auto const frame = m_heard.load(std::memory_order_acquire) & kFrameMask;
            if (span == 0 || frame >= m_tracks[heard].decoder->length()) return false;
            seekLocked(heard, frame);
            Track& track = m_tracks.front();
            track.fadeFrom = track.cursor;
            track.fadeTo = std::min(track.decoder->length(), track.cursor + span);
        }
        m_wake.notify_all();
        return true;
    }

    // The next block of `track`, which is being decoded. Over a crossfade the next track is decoded into it too.
    void Player::mix(Track& track, Block& block) {
        std::uint64_t span = crossfadeFrames(m_decoding);
        std::uint64_t to = track.decoder->length();
        if (span != 0 && track.fadeTo != 0) {
            span = track.fadeTo - track.fadeFrom;
            to = track.fadeTo;
        }
        std::size_t wanted = kBlockFrames;
        if (span != 0) {
            std::uint64_t const begin = to > span ? to - span : 0;
            // Stop exactly where the fade starts, and where it ends.
            std::uint64_t const edge = track.cursor < begin ? begin : to;
            wanted = static_cast<std::size_t>(std::min<std::uint64_t>(kBlockFrames, edge > track.cursor ? edge - track.cursor : 0));
        }
        block.frames = wanted ? track.decoder->read(block.samples.data(), wanted) : 0;

        if (span != 0 && to - std::min(to, track.cursor) <= span) {
            Track& next = m_tracks[m_decoding + 1];
            if (!m_fading) {
                if (next.cursor != 0) next.done = !next.decoder->seek(0);
                next.cursor = 0;
                m_fading = true;
            }
            std::array<float, kBlockFrames * kChannels> other;
            std::size_t const got = block.frames ? next.decoder->read(other.data(), block.frames) : 0;
            std::fill(other.begin() + got * kChannels, other.begin() + block.frames * kChannels, 0.0f);
            next.cursor += got;
            if (got < block.frames) next.done = true;
            for (std::size_t i = 0; i < block.frames; ++i) {
                float const in = 1.0f - static_cast<float>(to - track.cursor - i) / static_cast<float>(span);
                for (std::size_t c = 0; c < kChannels; ++c) {
                    float& sample = block.samples[i * kChannels + c];
                    sample = sample * (1.0f - in) + other[i * kChannels + c] * in;
                }
            }
            track.cursor += block.frames;
            track.done = block.frames < wanted || track.cursor >= to;
        } else {
            track.cursor += block.frames;
            track.done = block.frames < wanted;
        }
    }

    Player::Snapshot Player::snapshot() const {
        std::lock_guard lock(m_mutex);
        Snapshot out;
        out.underruns = m_underruns.load();
        if (m_tracks.empty()) return out;
        Track const& track = m_tracks[heardIndex()];
        auto const frame = m_heard.load(std::memory_order_acquire) & kFrameMask;
        out.id = track.id;
        std::uint32_t const rate = track.decoder->rate();
        out.positionMs = static_cast<std::int64_t>(frame * 1000 / rate);
        out.durationMs = static_cast<std::int64_t>(track.decoder->length() * 1000 / rate);
        out.state = endedLocked() ? State::Ended : m_playing.load() ? State::Playing : State::Paused;
        return out;
    }

    bool Player::pump() {
        std::lock_guard lock(m_mutex);
        if (m_tracks.empty()) return false;
        for (std::size_t heard = heardIndex(); heard > 0 && m_decoding > 0; --heard, --m_decoding) m_tracks.pop_front();

        std::uint32_t const write = m_write.load(std::memory_order_relaxed);
        std::uint32_t const used = write - m_read.load(std::memory_order_acquire);
        // render() may still be behind the last flush; the unsigned differences stay right across wrapping.
        if (used >= kBlocks || std::min(used, write - m_flushed) >= kAhead) return false;

        if (m_tracks[m_decoding].done) {
            if (m_decoding + 1 < m_tracks.size()) {
                Track& next = m_tracks[++m_decoding];
                // It may have been decoded before a seek went back to an earlier track. After a crossfade it
                // carries on from where the mixing left it.
                if (!m_fading) {
                    if (next.cursor != 0) next.done = !next.decoder->seek(0);
                    next.cursor = 0;
                }
                m_fading = false;
                return true;
            }
            if (m_endQueued) return false;
        }

        Track& track = m_tracks[m_decoding];
        Block& block = m_blocks[write % kBlocks];
        block.epoch = m_epoch.load(std::memory_order_relaxed);
        block.serial = track.serial;
        block.rate = track.decoder->rate();
        block.start = track.cursor;
        block.end = track.done;
        block.frames = 0;
        if (track.done) {
            m_endQueued = true;
        } else {
            mix(track, block);
            if (block.frames == 0) return true;
        }
        m_write.store(write + 1, std::memory_order_release);
        return true;
    }

    void Player::startDecoding() {
        if (m_thread.joinable()) return;
        m_thread = std::thread([this] {
            for (;;) {
                while (pump()) {
                    std::lock_guard lock(m_mutex);
                    if (m_quit) return;
                }
                std::unique_lock lock(m_mutex);
                // render() cannot signal without risking a stall, so a full buffer is checked again shortly.
                if (m_wake.wait_for(lock, std::chrono::milliseconds(10), [this] { return m_quit; })) return;
            }
        });
    }

    std::size_t Player::render(float* out, std::size_t frames, std::uint32_t* rate) noexcept {
        std::fill_n(out, frames * kChannels, 0.0f);
        bool const playing = m_playing.load();
        std::int64_t const fadeMs = m_fadeMs.load();
        float const target = playing ? 1.0f : 0.0f;
        std::uint32_t read = m_read.load(std::memory_order_relaxed);
        std::size_t filled = 0;
        std::uint32_t current = m_rate;
        bool rateChanged = false;
        while (read != m_write.load(std::memory_order_acquire)) {
            Block const& block = m_blocks[read % kBlocks];
            // Read after m_write, so it is at least as new as any block seen above.
            if (block.epoch != m_epoch.load(std::memory_order_acquire)) {
                ++read;
                m_offset = 0;
                continue;
            }
            if (fadeMs == 0) m_gain = target;
            else if (block.epoch != m_fadedIn && block.epoch == m_loaded.load(std::memory_order_acquire)) m_gain = 0.0f;
            m_fadedIn = block.epoch;
            if ((!playing && m_gain <= 0.0f) || filled == frames) break;
            if (block.end) {
                m_ended.store(true);
                ++read;
                continue;
            }
            if (filled != 0 && block.rate != current) {
                rateChanged = true;
                break;
            }
            current = block.rate;
            m_ended.store(false);
            std::size_t count = std::min(frames - filled, block.frames - m_offset);
            float const* const in = block.samples.data() + m_offset * kChannels;
            float* const to = out + filled * kChannels;
            if (m_gain == target && target == 1.0f) {
                std::copy_n(in, count * kChannels, to);
            } else {
                float const step = 1000.0f / (static_cast<float>(fadeMs) * static_cast<float>(current));
                std::size_t i = 0;
                for (; i < count && (playing || m_gain > 0.0f); ++i) {
                    m_gain = playing ? std::min(1.0f, m_gain + step) : std::max(0.0f, m_gain - step);
                    for (std::size_t c = 0; c < kChannels; ++c) to[i * kChannels + c] = in[i * kChannels + c] * m_gain;
                }
                count = i; // a finished fade out keeps the rest for later
            }
            filled += count;
            m_flowing = block.epoch;
            m_offset += count;
            publish(block.serial, block.start + m_offset);
            if (m_offset == block.frames) {
                ++read;
                m_offset = 0;
            }
        }
        m_read.store(read, std::memory_order_release);
        if (filled != 0) {
            m_effects.process(out, filled, m_normalize.load(), m_loudness.load(), m_resonance.load());
            float const volume = m_volume.load();
            if (volume != 1.0f || m_applied != 1.0f) {
                // Slid across the buffer, so a change does not click.
                float const step = (volume - m_applied) / static_cast<float>(filled);
                for (std::size_t i = 0; i < filled; ++i) {
                    float const gain = m_applied + step * static_cast<float>(i + 1);
                    for (std::size_t k = i * kChannels; k < (i + 1) * kChannels; ++k)
                        out[k] = softLimit(out[k] * gain);
                }
                m_applied = volume;
            }
        }
        // Waiting for the first block after a load or seek is not an underrun.
        if (playing && filled < frames && !rateChanged && !m_ended.load() && m_flowing == m_epoch.load())
            m_underruns.fetch_add(1);
        if (rate) *rate = current ? current : 48000;
        return filled;
    }

} // namespace XIME::Media
