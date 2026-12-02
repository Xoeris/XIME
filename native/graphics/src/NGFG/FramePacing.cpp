#include <XIME/Graphics/NGFG/FramePacing.hpp>

#include <algorithm>
#include <cmath>

namespace XIME::Graphics::NGFG {

    void FramePacing::init(FramePacingConfig const& config) {
        setConfig(config);
        reset();
    }

    void FramePacing::reset() {
        m_metrics = {};
        m_hasPreviousTimestamp = false;
        m_emaFrameMs = 1000.0 / std::max(30.0f, m_config.targetRefreshHz);
        m_emaJitterMs = 0.0;
    }

    void FramePacing::setConfig(FramePacingConfig const& config) {
        m_config = config;
        m_config.targetRefreshHz = std::clamp(m_config.targetRefreshHz, 30.0f, 480.0f);
        m_config.frameMultiplier = std::clamp(m_config.frameMultiplier, 1, 4);
        m_config.maxAddedLatencyMs = std::clamp(m_config.maxAddedLatencyMs, 4.0f, 100.0f);
        m_config.minRealFPS = std::clamp(m_config.minRealFPS, 10.0f, 120.0f);
        m_config.smoothingAlpha = std::clamp(m_config.smoothingAlpha, 0.05f, 0.5f);
    }

    PacingDecision FramePacing::onRealFramePresented() {
        auto now = Clock::now();
        m_metrics.realFrameCount++;

        PacingDecision decision;
        if (!m_hasPreviousTimestamp) {
            m_lastRealFrameTime = now;
            m_hasPreviousTimestamp = true;
            return decision;
        }

        double deltaMs = std::chrono::duration<double, std::milli>(now - m_lastRealFrameTime).count();
        m_lastRealFrameTime = now;

        // Clamp pathological pause/background spikes so EMA stays responsive
        deltaMs = std::clamp(deltaMs, 1.0, 250.0);

        double jitter = std::abs(deltaMs - m_emaFrameMs);
        double alpha = static_cast<double>(m_config.smoothingAlpha);
        m_emaFrameMs = m_emaFrameMs * (1.0 - alpha) + deltaMs * alpha;
        m_emaJitterMs = m_emaJitterMs * (1.0 - alpha) + jitter * alpha;

        float realFPS = static_cast<float>(1000.0 / std::max(m_emaFrameMs, 0.1));
        // Holding 1 real frame for interpolation adds ~0.5..1.0 real frame interval of latency
        float addedLatencyMs = static_cast<float>(m_emaFrameMs * 0.5);

        bool belowMinFPS = realFPS < m_config.minRealFPS;
        bool exceedsLatencyBudget = addedLatencyMs > m_config.maxAddedLatencyMs;
        bool alreadyAtRefreshCap = realFPS >= (m_config.targetRefreshHz * 0.96f);

        m_metrics.realFPS = realFPS;
        m_metrics.avgRealFrameMs = static_cast<float>(m_emaFrameMs);
        m_metrics.jitterMs = static_cast<float>(m_emaJitterMs);
        m_metrics.estimatedAddedLatencyMs = addedLatencyMs;
        m_metrics.throttledByLatency = exceedsLatencyBudget || belowMinFPS;

        if (m_config.frameMultiplier <= 1 || m_metrics.throttledByLatency || alreadyAtRefreshCap) {
            m_metrics.displayedFPS = realFPS;
            decision.shouldGenerate = false;
            decision.generatedFramesToEmit = 0;
            decision.targetIntervalMs = m_emaFrameMs;
            return decision;
        }

        int desiredExtra = m_config.frameMultiplier - 1;
        // Cap generated frames so displayed FPS stays paced smoothly to targetRefreshHz
        int maxUsefulExtra = std::max(
            0,
            static_cast<int>(std::floor(m_config.targetRefreshHz / std::max(realFPS, 1.0f))) - 1
        );
        int extraToEmit = std::min(desiredExtra, std::max(1, maxUsefulExtra));

        decision.shouldGenerate = extraToEmit > 0;
        decision.generatedFramesToEmit = extraToEmit;
        decision.interpolationPhase = computePhase(0, extraToEmit);
        decision.targetIntervalMs = m_emaFrameMs / static_cast<double>(extraToEmit + 1);

        m_metrics.displayedFPS = realFPS * static_cast<float>(extraToEmit + 1);
        return decision;
    }

    void FramePacing::onGeneratedFramePresented() {
        m_metrics.generatedFrameCount++;
    }

    float FramePacing::computePhase(int generatedIndex, int totalGenerated) noexcept {
        if (totalGenerated <= 0) return 0.5f;
        return static_cast<float>(generatedIndex + 1) / static_cast<float>(totalGenerated + 1);
    }

} // namespace XIME::Graphics::NGFG
