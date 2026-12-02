#include <XIME/Media/Queue.hpp>

#include <algorithm>
#include <utility>

namespace XIME::Media {

    namespace {
        // java.util.Random's generator.
        constexpr std::uint64_t kMultiplier = 0x5DEECE66DULL;
        constexpr std::uint64_t kMask = (1ULL << 48) - 1;
    }

    Queue::Queue(std::int64_t seed) noexcept : m_seed((static_cast<std::uint64_t>(seed) ^ kMultiplier) & kMask) {}

    // Uniform in [0, bound), bound > 0, as java.util.Random.nextInt(bound).
    std::int32_t Queue::random(std::int32_t bound) noexcept {
        auto next31 = [this] {
            m_seed = (m_seed * kMultiplier + 0xB) & kMask;
            return static_cast<std::int32_t>(m_seed >> 17);
        };
        std::int32_t r = next31();
        std::int32_t const m = bound - 1;
        if ((bound & m) == 0) return static_cast<std::int32_t>((static_cast<std::int64_t>(bound) * r) >> 31);
        // Reject the incomplete last block (Java detects it through int overflow).
        for (std::int32_t u = r; static_cast<std::int64_t>(u) - (r = u % bound) + m > INT32_MAX; u = next31()) {}
        return r;
    }

    void Queue::shuffleActive() noexcept {
        for (int i = size(); i > 1; --i)
            std::swap(m_active[static_cast<size_t>(i - 1)], m_active[static_cast<size_t>(random(i))]);
    }

    void Queue::rebuild() {
        Item const playing = current();
        m_active = m_original;
        if (m_shuffle) shuffleActive();
        if (playing != kNone) {
            auto const it = std::find(m_active.begin(), m_active.end(), playing);
            m_current = it == m_active.end() ? -1 : static_cast<int>(it - m_active.begin());
        } else {
            m_current = m_active.empty() ? -1 : 0;
        }
    }

    void Queue::setItems(std::vector<Item> items) {
        m_original = std::move(items);
        rebuild();
    }

    void Queue::setShuffle(bool enabled) {
        m_shuffle = enabled;
        rebuild();
    }

    Queue::Item Queue::current() const noexcept {
        return m_current >= 0 && m_current < size() ? m_active[static_cast<size_t>(m_current)] : kNone;
    }

    void Queue::jumpTo(int index) noexcept {
        if (index >= 0 && index < size()) m_current = index;
    }

    Queue::Item Queue::peekNext() const noexcept {
        if (m_active.empty()) return kNone;
        if (m_repeat == Repeat::One) return current();
        int index = m_current + 1;
        if (index >= size()) {
            if (m_repeat != Repeat::All) return kNone;
            index = 0;
        }
        return m_active[static_cast<size_t>(index)];
    }

    Queue::Item Queue::peekPrevious() const noexcept {
        if (m_active.empty()) return kNone;
        if (m_repeat == Repeat::One) return current();
        int index = m_current - 1;
        if (index < 0) index = m_repeat == Repeat::All ? size() - 1 : 0;
        return m_active[static_cast<size_t>(index)];
    }

    Queue::Item Queue::next() noexcept {
        if (m_active.empty()) return kNone;
        if (m_repeat == Repeat::One) return current();
        if (++m_current >= size()) {
            if (m_repeat != Repeat::All) {
                m_current = size() - 1;
                return kNone;
            }
            m_current = 0;
        }
        return m_active[static_cast<size_t>(m_current)];
    }

    Queue::Item Queue::previous() noexcept {
        if (m_active.empty()) return kNone;
        if (--m_current < 0) m_current = m_repeat == Repeat::All ? size() - 1 : 0;
        return m_active[static_cast<size_t>(m_current)];
    }

    bool Queue::remove(int position) {
        if (position < 0 || position >= size()) return false;
        m_active.erase(m_active.begin() + position);
        if (position < m_current) --m_current;
        else if (position == m_current && m_current >= size()) m_current = size() - 1;
        return true;
    }

    bool Queue::move(int from, int to) {
        if (from < 0 || from >= size() || to < 0 || to >= size()) return false;
        Item const item = m_active[static_cast<size_t>(from)];
        m_active.erase(m_active.begin() + from);
        m_active.insert(m_active.begin() + to, item);
        if (m_current == from) m_current = to;
        else if (from < m_current && to >= m_current) --m_current;
        else if (from > m_current && to <= m_current) ++m_current;
        return true;
    }

} // namespace XIME::Media
