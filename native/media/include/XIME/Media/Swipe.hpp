#pragma once

#include <cstdint>

// Decisions for dragging a player open or closed. Coordinates and velocities are in pixels; times in milliseconds.
namespace XIME::Media::Swipe {

    /// Follows one finger. A direction needs real travel, and reversing it needs real travel back.
    struct Motion {
        float lastY = 0, turningPoint = 0, segmentStart = 0;
        std::int32_t direction = 0; ///< 1 down, -1 up, 0 not yet moved
        std::int64_t lastMotionTime = 0;

        void reset(float y, std::int64_t time) noexcept;
        void add(float y, std::int64_t time, float slop) noexcept;
        /// No movement for 100 ms.
        bool stopped(std::int64_t now) const noexcept;
        /**
         * The direction of the last movement, for the decision when the finger is lifted. Pausing does not change it
         * (only the speed goes stale), but it is 0 if the last stretch was shorter than twice the slop.
         */
        int releaseDirection(float slop) const noexcept;
    };

    /// Whether a drag is vertical enough to start.
    bool canStart(float dx, float dy, float slop) noexcept;

    /// How far open or closed the drag is, from 0 to 1.
    float progress(float offsetY, float travel, bool startedCollapsed) noexcept;

    /// Whether lifting the finger completes the transition. A deliberate reverse flick cancels it.
    bool shouldCommit(bool cancelled, float progress, float directedVelocity, float horizontalVelocity,
                      float minimumVelocity, float distance, float slop) noexcept;

} // namespace XIME::Media::Swipe
