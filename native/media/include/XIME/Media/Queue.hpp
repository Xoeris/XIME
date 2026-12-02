#pragma once

#include <cstddef>
#include <cstdint>
#include <vector>

namespace XIME::Media {

    /**
     * Playback queue logic shared by every platform. Items are opaque ids chosen by the caller, who maps them to
     * tracks; equal ids are the same track, and kNone stands for "no item". Not thread-safe.
     */
    class Queue {
    public:
        using Item = std::uint64_t;
        static constexpr Item kNone = 0;

        enum class Repeat { None, One, All };

        /// Shuffles are reproducible: the same seed gives the order java.util.Collections.shuffle gives with
        /// java.util.Random(seed).
        explicit Queue(std::int64_t seed) noexcept;

        /// Replaces the list. The current item stays current if the new list has it; if it does not, the index is -1.
        void setItems(std::vector<Item> items);
        /// Rebuilds the order now.
        void setShuffle(bool enabled);
        /// Only records the setting; it applies at the next rebuild.
        void setShuffleSilently(bool enabled) noexcept { m_shuffle = enabled; }
        void setRepeat(Repeat mode) noexcept { m_repeat = mode; }
        bool shuffle() const noexcept { return m_shuffle; }
        Repeat repeat() const noexcept { return m_repeat; }

        /// Items in playing order.
        std::vector<Item> const& items() const noexcept { return m_active; }
        int currentIndex() const noexcept { return m_current; }
        Item current() const noexcept;
        void jumpTo(int index) noexcept;

        Item peekNext() const noexcept;
        Item peekPrevious() const noexcept;
        /// Advances. At the end without Repeat::All it stays on the last item and returns kNone.
        Item next() noexcept;
        /// Goes back. At the start without Repeat::All it stays on the first item and returns it.
        Item previous() noexcept;

        /// Removes from the playing order only: a rebuild (shuffle change) brings the item back.
        bool remove(int position);
        bool move(int from, int to);

    private:
        int size() const noexcept { return static_cast<int>(m_active.size()); }
        void rebuild();
        void shuffleActive() noexcept;
        std::int32_t random(std::int32_t bound) noexcept;

        std::vector<Item> m_original, m_active;
        std::uint64_t m_seed;
        int m_current = -1;
        bool m_shuffle = false;
        Repeat m_repeat = Repeat::None;
    };

} // namespace XIME::Media
