#pragma once

#include <cstddef>

namespace XIME::Media {

    /// What the player does to its output: loudness normalization, then the "resonance" band-pass. Both behave like
    /// the Java code of XIME.Media they replaced, on interleaved stereo float. Not for use from two threads.
    class Effects {
    public:
        void process(float* samples, std::size_t frames, bool normalize, float targetLoudness, int resonance) noexcept;

    private:
        float m_peak = 0.0f;
        float m_gain = 1.0f;
        int m_level = 0;
        double b0 = 0, b2 = 0, a1 = 0, a2 = 0;
        double m_x1[2] = {}, m_x2[2] = {}, m_y1[2] = {}, m_y2[2] = {};
    };

} // namespace XIME::Media
