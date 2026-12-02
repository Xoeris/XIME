#pragma once

#include <XIME/Export.hpp>

#include <chrono>
#include <cstdint>

namespace XIME::Graphics::NGFG {

    struct FramePacingConfig {
        /// Target display refresh rate in Hz (e.g., 60, 90, 120, 144, 240).
        float targetRefreshHz = 120.0f;
        /// Desired frame multiplier (2 = 1 generated frame per real frame, 3 = 2 generated frames).
        int frameMultiplier = 2;
        /// Maximum acceptable added latency in milliseconds before throttling frame generation.
        float maxAddedLatencyMs = 20.0f;
        /// Minimum real FPS required to keep frame generation active (prevents excessive input lag).
        float minRealFPS = 24.0f;
        /// Exponential moving average smoothing factor for frame-time estimation (0.05..0.5).
        float smoothingAlpha = 0.15f;
    };

    struct PacingDecision {
        bool shouldGenerate = false;
        int generatedFramesToEmit = 0;
        float interpolationPhase = 0.5f;
        double targetIntervalMs = 8.333;
    };

    struct PacingMetrics {
        float realFPS = 0.0f;
        float displayedFPS = 0.0f;
        float avgRealFrameMs = 0.0f;
        float estimatedAddedLatencyMs = 0.0f;
        float jitterMs = 0.0f;
        bool throttledByLatency = false;
        uint64_t realFrameCount = 0;
        uint64_t generatedFrameCount = 0;
    };

    /**
     * XIME.Graphics.NGFG.FramePacing
     *
     * Latency-aware frame pacing governor.
     * Monitors real rendered frame times, jitter, and latency budget to schedule
     * intermediate frames smoothly without inflating input latency.
     */
    class XIME_DLL FramePacing {
    public:
        FramePacing() = default;

        void init(FramePacingConfig const& config = {});
        void reset();

        void setConfig(FramePacingConfig const& config);
        FramePacingConfig const& getConfig() const noexcept { return m_config; }

        /**
         * Record arrival of a newly rendered game frame and compute the pacing
         * decision for intermediate frame generation.
         */
        PacingDecision onRealFramePresented();

        /// Record that a generated frame was emitted (updates displayed FPS & telemetry).
        void onGeneratedFramePresented();

        /// Compute normalized interpolation phase t for the i-th generated frame out of count.
        static float computePhase(int generatedIndex, int totalGenerated) noexcept;

        PacingMetrics const& getMetrics() const noexcept { return m_metrics; }

    private:
        using Clock = std::chrono::steady_clock;

        FramePacingConfig m_config;
        PacingMetrics m_metrics;
        Clock::time_point m_lastRealFrameTime{};
        bool m_hasPreviousTimestamp = false;
        double m_emaFrameMs = 16.667;
        double m_emaJitterMs = 0.0;
    };

} // namespace XIME::Graphics::NGFG
