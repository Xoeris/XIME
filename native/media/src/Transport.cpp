#include <XIME/Media/Player.hpp>
#include <XIME/Media/Transport.hpp>

#include <algorithm>

namespace XIME::Media {

    Transport::Transport(Player& player, std::uint64_t seed) : m_player(player), m_random(seed) {}

    void Transport::setCrossfade(std::int64_t milliseconds) {
        m_half = std::clamp<std::int64_t>(milliseconds, 0, 60'000) / 2;
        m_player.setFade(m_half);
    }

    void Transport::reset(int index) noexcept {
        m_history.clear();
        m_before = kNone;
        m_current = index;
    }

    void Transport::cue(int index) {
        cancel();
        m_playing = false;
        m_player.stop();
        reset(index);
    }

    void Transport::change(int count, int index, std::int64_t now) {
        if (index < 0 || index >= count) return;
        bool const waiting = m_pending;
        m_fadeInStart = -1;
        // After several quick skips the song still heard is the first one.
        if (m_before == kNone) {
            m_before = m_current;
            m_addedHistory = false;
        }
        if (m_shuffle && m_current >= 0 && m_current != index) {
            m_history.push_back(m_current);
            m_addedHistory = true;
        }
        m_current = index;
        ++m_serial;
        // A second skip keeps the fade out already running. A paused or ended song has nothing to fade.
        if (!waiting) {
            bool const fade = m_half > 0 && m_player.snapshot().state == Player::State::Playing;
            if (fade) m_player.pause();
            m_due = fade ? now + m_half + kDrainMs : now;
        }
        m_pending = true;
        m_playing = true;
    }

    int Transport::nextIndex(int count, bool manual) {
        if (m_repeat == Queue::Repeat::One && !manual) return m_current;
        if (!m_shuffle) {
            if (m_current + 1 < count) return m_current + 1;
            // A skip on the last song wraps to the first; only running out there stops (repeat off).
            return (m_repeat == Queue::Repeat::All || manual) && count > 0 ? 0 : kNone;
        }
        auto const pick = [&](bool unplayedOnly) {
            std::vector<int> open;
            for (int i = 0; i < count; ++i) {
                if (unplayedOnly && (i == m_current || std::find(m_history.begin(), m_history.end(), i) != m_history.end()))
                    continue;
                open.push_back(i);
            }
            return open;
        };
        auto open = pick(true);
        if (open.empty()) {
            if (m_repeat == Queue::Repeat::None && !manual) return kNone;
            m_history.clear();
            open = pick(false);
            if (open.size() > 1) open.erase(std::remove(open.begin(), open.end(), m_current), open.end());
        }
        if (open.empty()) return kNone;
        return open[std::uniform_int_distribution<std::size_t>(0, open.size() - 1)(m_random)];
    }

    void Transport::next(int count, bool manual, std::int64_t now) {
        int const target = nextIndex(count, manual);
        if (target == kNone)
            stop();
        else
            change(count, target, now);
    }

    void Transport::previous(int count, std::int64_t now) {
        auto const heard = m_player.snapshot();
        if (heard.state != Player::State::Idle && heard.positionMs > kRestartThresholdMs) {
            restoreIndex();
            cancel();
            m_player.seek(0);
            m_player.play();
            m_playing = true;
            return;
        }
        int target;
        if (m_shuffle && !m_history.empty()) {
            target = m_history.back();
            m_history.pop_back();
        } else {
            // Previous on the first song wraps to the last, like next.
            target = m_current - 1;
            if (target < 0) target = std::max(0, count - 1);
        }
        change(count, target, now);
    }

    void Transport::pause() {
        restoreIndex();
        cancel();
        m_playing = false;
        m_player.pause();
    }

    void Transport::resume(std::int64_t now) {
        restoreIndex();
        cancel();
        if (m_player.snapshot().state != Player::State::Idle) {
            m_player.play();
            m_playing = true;
        } else if (m_current >= 0) {
            // Stopped: start the current song again, through tick().
            ++m_serial;
            m_pending = true;
            m_due = now;
            m_playing = true;
        }
    }

    void Transport::stop() {
        restoreIndex();
        cancel();
        m_playing = false;
        m_player.stop();
    }

    int Transport::tick(int count, std::int64_t now) {
        if (m_fadeInStart >= 0 && now - m_fadeInStart >= m_half) m_fadeInStart = -1;
        if (!m_pending && m_playing) {
            auto const heard = m_player.snapshot();
            if (heard.state == Player::State::Ended) {
                next(count, false, now);
            } else if (m_half > 0 && m_fadeInStart < 0 && heard.state == Player::State::Playing && heard.durationMs > 0) {
                std::int64_t const left = heard.durationMs - heard.positionMs;
                if (left <= m_half && left > 100) {
                    // Nothing following is not a stop here: the song plays to its end first.
                    int const target = nextIndex(count, false);
                    if (target != kNone) change(count, target, now);
                }
            }
        }
        if (!m_pending || now < m_due) return kNone;
        m_pending = false;
        m_before = kNone;
        return m_current;
    }

    void Transport::loaded(bool ok, std::int64_t now) {
        if (!ok) {
            m_playing = false;
            m_player.stop();
            return;
        }
        m_player.play();
        m_fadeInStart = m_half > 0 ? now : -1;
    }

    float Transport::fadeProgress(std::int64_t now) const noexcept {
        if (m_fadeInStart < 0 || m_half <= 0) return -1.0f;
        return std::clamp(static_cast<float>(now - m_fadeInStart) / static_cast<float>(m_half), 0.0f, 1.0f);
    }

    void Transport::restoreIndex() noexcept {
        if (m_before == kNone) return;
        if (m_addedHistory && !m_history.empty()) m_history.pop_back();
        m_addedHistory = false;
        m_current = m_before;
        m_before = kNone;
    }

    void Transport::cancel() noexcept {
        m_pending = false;
        m_fadeInStart = -1;
    }

} // namespace XIME::Media
