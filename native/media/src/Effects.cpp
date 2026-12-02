#include <XIME/Media/Effects.hpp>

#include <algorithm>
#include <cmath>
#include <numbers>

namespace XIME::Media {

    void Effects::process(float* samples, std::size_t frames, bool normalize, float targetLoudness,
                          int resonance) noexcept {
        std::size_t const count = frames * 2;

        if (!normalize) {
            m_peak = 0.0f;
            m_gain = 1.0f;
        } else {
            // A peak follower with an instant attack and a slow decay, one step per call.
            float peak = 0.0f;
            for (std::size_t i = 0; i < count; ++i) peak = std::max(peak, std::fabs(samples[i]));
            m_peak = peak > m_peak ? peak : m_peak * 0.999f + peak * 0.001f;
            if (m_peak > 0.01f) m_gain = m_gain * 0.95f + std::min(targetLoudness / m_peak, 2.0f) * 0.05f;
            if (m_gain <= 0.98f || m_gain >= 1.02f) {
                for (std::size_t i = 0; i < count; ++i) samples[i] = std::clamp(samples[i] * m_gain, -1.0f, 1.0f);
            }
        }

        if (resonance <= 0) return;
        if (resonance != m_level) {
            m_level = resonance;
            // 1.5 kHz, computed for 44.1 kHz whatever the track's rate is, as before.
            double const omega = 2.0 * std::numbers::pi * 1500.0 / 44100.0;
            double const alpha = std::sin(omega) / (2.0 * (0.5 + resonance / 100.0 * 4.0));
            double const a0 = 1.0 + alpha;
            b0 = alpha / a0;
            b2 = -alpha / a0;
            a1 = -2.0 * std::cos(omega) / a0;
            a2 = (1.0 - alpha) / a0;
        }
        for (std::size_t i = 0; i < count; ++i) {
            std::size_t const c = i % 2;
            double const x = samples[i];
            double const y = b0 * x + b2 * m_x2[c] - a1 * m_y1[c] - a2 * m_y2[c];
            m_x2[c] = m_x1[c];
            m_x1[c] = x;
            m_y2[c] = m_y1[c];
            m_y1[c] = y;
            samples[i] = static_cast<float>(std::clamp(y, -1.0, 1.0));
        }
    }

} // namespace XIME::Media
