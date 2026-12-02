#pragma once

#include <XIME/Media/Effects.hpp>

#include <array>
#include <atomic>
#include <condition_variable>
#include <cstddef>
#include <cstdint>
#include <deque>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>

namespace XIME::Media {

    class Decoder;

    /// Plays audio files, joining a track to the next one without a gap or with a crossfade.
    ///
    /// Three kinds of caller: the app (any thread) controls it, pump() decodes ahead into a buffer, and render() takes
    /// audio out of that buffer. render() never blocks or allocates, so a device callback can call it.
    class Player {
    public:
        static constexpr std::uint32_t kChannels = 2;

        enum class State { Idle, Paused, Playing, Ended };

        struct Snapshot {
            State state = State::Idle;
            std::uint64_t id = 0;         // the track being heard
            std::int64_t positionMs = 0;
            std::int64_t durationMs = 0;  // 0 when the file does not say
            std::uint64_t underruns = 0;  // times render() ran out of decoded audio while playing
        };

        /// A sample rate of 0 plays every track at its own rate: render() reports it and the output follows.
        explicit Player(std::uint32_t sampleRate = 48000);
        ~Player();
        Player(Player const&) = delete;
        Player& operator=(Player const&) = delete;

        /// Replaces the current and next tracks. Playing or paused stays as it was. False, changing nothing, if the
        /// file (a UTF-8 path) cannot be decoded.
        bool load(std::string const& path, std::uint64_t id);
        /// The track to continue with when the one being heard ends. False if there is none to follow or on a bad file.
        bool setNext(std::string const& path, std::uint64_t id);
        void clearNext();

        void play();   // after the end, starts the last track again
        void pause();
        void stop();   // forgets the tracks
        void seek(std::int64_t positionMs);

        /// How long play(), pause() and a newly loaded track take to fade. 0 (the default) switches at once.
        void setFade(std::int64_t milliseconds) noexcept;
        /// Overlaps the end of a track with the start of the next one, when both have the same rate. 0 turns it off.
        void setCrossfade(std::int64_t milliseconds);
        /// Starts crossfading to the next track now. False if crossfade is off or there is no suitable next track.
        bool crossfadeToNext();
        void setNormalization(bool enabled, float targetLoudness) noexcept; // target 0..2
        void setResonance(bool enabled, int level) noexcept;                // level 0..100
        /// Gain of this player, 0 to 8; above 1 amplifies and clips at full scale. Changes are smoothed.
        void setVolume(float volume) noexcept;
        Snapshot snapshot() const;

        std::uint32_t sampleRate() const noexcept { return m_rate; }

        /// Fills `out` with up to `frames` frames of interleaved stereo float, zero past what it returns, and stores
        /// their sample rate in `rate`. It stops short where the rate changes. One thread only.
        std::size_t render(float* out, std::size_t frames, std::uint32_t* rate = nullptr) noexcept;

        /// Decodes one block ahead. False when there is nothing to do. Call it yourself, or use startDecoding().
        bool pump();
        /// Runs pump() on the player's own thread until destruction.
        void startDecoding();

    private:
        static constexpr std::size_t kBlockFrames = 512;
        static constexpr std::uint32_t kAhead = 64;   // blocks decoded ahead: 0.7 s at 48 kHz
        // Twice that, so new audio fits at once while render() has not yet dropped the old. A power of two, so the
        // counters may wrap.
        static constexpr std::uint32_t kBlocks = 2 * kAhead;

        struct Block {
            std::uint32_t epoch = 0;
            std::uint32_t serial = 0;
            std::uint32_t rate = 0;
            std::uint64_t start = 0; // position of the first frame in its track
            std::size_t frames = 0;
            bool end = false;        // nothing follows
            std::array<float, kBlockFrames * kChannels> samples;
        };

        struct Track {
            std::uint32_t serial = 0;
            std::uint64_t id = 0;
            std::unique_ptr<Decoder> decoder;
            std::uint64_t cursor = 0; // frames decoded
            bool done = false;
            std::uint64_t fadeFrom = 0, fadeTo = 0; // a crossfade asked for with crossfadeToNext(); 0, 0 if none
        };

        std::size_t heardIndex() const;                       // locked
        bool endedLocked() const;
        void flush();                                         // locked: forget the decoded audio
        void seekLocked(std::size_t index, std::uint64_t frame);
        void dropAfterHeard();                                // locked
        void publish(std::uint32_t serial, std::uint64_t frame) noexcept;
        void mix(Track& track, Block& block);                 // locked: decodes one block, crossfading if due
        std::uint64_t crossfadeFrames(std::size_t index) const; // locked: 0 if track `index` cannot fade into the next

        std::uint32_t const m_rate;

        mutable std::mutex m_mutex;     // the app and the decoding thread; render() never takes it
        std::deque<Track> m_tracks;     // oldest still audible first
        std::size_t m_decoding = 0;
        std::uint32_t m_serial = 0;
        bool m_endQueued = false;
        bool m_fading = false;          // the track after the decoding one is already being mixed in
        std::int64_t m_crossfadeMs = 0;
        std::uint32_t m_flushed = 0;    // blocks before this one are stale

        // Single producer (pump), single consumer (render).
        std::vector<Block> m_blocks;
        std::atomic<std::uint32_t> m_write{0};
        std::atomic<std::uint32_t> m_read{0};
        std::atomic<std::uint32_t> m_epoch{0}; // blocks from an older epoch are thrown away unheard
        std::size_t m_offset = 0;              // render() only
        std::uint32_t m_flowing = 0;           // render() only: the epoch audio last came from
        float m_gain = 0.0f;                   // render() only: the play, pause and load fade
        std::uint32_t m_fadedIn = 0;           // render() only: the loaded epoch whose fade in has started
        Effects m_effects;                     // render() only

        std::atomic<std::int64_t> m_fadeMs{0};
        std::atomic<std::uint32_t> m_loaded{0}; // the epoch of the last load()
        std::atomic<bool> m_normalize{false};
        std::atomic<float> m_loudness{0.8f};
        std::atomic<int> m_resonance{0};       // level, 0 when off
        std::atomic<float> m_volume{1.0f};
        float m_applied = 1.0f;                // render() only: the volume reached so far

        std::atomic<std::uint64_t> m_heard{0}; // serial and frame, in one value so they always agree
        std::atomic<bool> m_playing{false};
        std::atomic<bool> m_ended{false};
        std::atomic<std::uint64_t> m_underruns{0};

        std::thread m_thread;
        std::condition_variable m_wake;
        bool m_quit = false;
    };

} // namespace XIME::Media
