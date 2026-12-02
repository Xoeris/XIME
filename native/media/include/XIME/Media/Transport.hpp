#pragma once

#include <XIME/Media/Queue.hpp>

#include <cstdint>
#include <random>
#include <vector>

namespace XIME::Media {

    class Player;

    /**
     * The desktop apps' playback rules over a Player: which track comes next, previous, shuffle, repeat, and the
     * two-half song change (the old song fades out over half the crossfade, then the new one fades in over the same).
     *
     * The caller keeps the list of tracks and refers to them by position. When tick() returns a position, the caller
     * loads that track into the player and reports with loaded(). After each change() or next() it should remember the
     * track at index(), because the list may be edited while the old song is still fading out.
     *
     * Times are milliseconds from any steady clock. Not thread-safe, and the loading in between must be covered by the
     * same lock.
     */
    class Transport {
    public:
        static constexpr int kNone = -1;
        /// Previous restarts the current song past this position.
        static constexpr std::int64_t kRestartThresholdMs = 3000;
        /// Given to the sound device to play the end of a fade out before the next song replaces it.
        static constexpr std::int64_t kDrainMs = 40;

        Transport(Player& player, std::uint64_t seed);

        void setCrossfade(std::int64_t milliseconds);
        void setShuffle(bool enabled) noexcept { m_shuffle = enabled; }
        void setRepeat(Queue::Repeat mode) noexcept { m_repeat = mode; }

        /// The list was replaced; `index` is the current track's position in it. Playback is not touched.
        void reset(int index) noexcept;
        /// Stops, and makes `index` current without starting it. The caller then loads it and may seek.
        void cue(int index);
        /// Changes to the track at `index`.
        void change(int count, int index, std::int64_t now);
        /// `manual` is a skip by the listener; otherwise the song ran out. Stops when nothing follows.
        void next(int count, bool manual, std::int64_t now);
        void previous(int count, std::int64_t now);
        void pause();
        void resume(std::int64_t now);
        void stop();

        /// Moves time on. Returns the position to load now, or kNone. Call it every few tens of milliseconds.
        int tick(int count, std::int64_t now);
        /// Whether the track tick() asked for is in the player.
        void loaded(bool ok, std::int64_t now);

        int index() const noexcept { return m_current; }
        /// What the listener asked for: true from the moment a song is started until pause, stop or the end.
        bool playing() const noexcept { return m_playing; }
        /// Goes up with every change of song.
        std::uint32_t serial() const noexcept { return m_serial; }
        /// How far the new song's fade in has come, 0 to 1, or -1 when none is running.
        float fadeProgress(std::int64_t now) const noexcept;
        std::int64_t halfFadeMs() const noexcept { return m_half; }

    private:
        int nextIndex(int count, bool manual);
        void restoreIndex() noexcept;
        void cancel() noexcept;

        Player& m_player;
        std::mt19937_64 m_random;
        std::vector<int> m_history; // positions left behind while shuffling
        Queue::Repeat m_repeat = Queue::Repeat::None;
        bool m_shuffle = false;
        bool m_playing = false;
        int m_current = kNone;
        bool m_pending = false;     // a change waits for its time
        std::int64_t m_due = 0;
        // While the old song still fades out, m_current already names the new one: these undo that.
        int m_before = kNone;
        bool m_addedHistory = false;
        std::int64_t m_half = 0;
        std::int64_t m_fadeInStart = -1;
        std::uint32_t m_serial = 0;
    };

} // namespace XIME::Media
