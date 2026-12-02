#include <XIME/Media/Swipe.hpp>

#include <cmath>
#include <limits>

namespace XIME::Media::Swipe {

    namespace {

        // Java's Math.max and Math.min: NaN wins, and -0 is below +0 (std::fmax and fmin differ on both).
        float larger(float a, float b) noexcept {
            if (std::isnan(a) || std::isnan(b)) return std::numeric_limits<float>::quiet_NaN();
            if (a == b) return std::signbit(a) ? b : a;
            return a > b ? a : b;
        }
        float smaller(float a, float b) noexcept {
            if (std::isnan(a) || std::isnan(b)) return std::numeric_limits<float>::quiet_NaN();
            if (a == b) return std::signbit(a) ? a : b;
            return a < b ? a : b;
        }

    } // namespace

    void Motion::reset(float y, std::int64_t time) noexcept {
        lastY = turningPoint = segmentStart = y;
        direction = 0;
        lastMotionTime = time;
    }

    void Motion::add(float y, std::int64_t time, float slop) noexcept {
        if (std::fabs(y - lastY) >= 0.5f) lastMotionTime = time;
        lastY = y;
        if (direction == 0) {
            if (std::fabs(y - turningPoint) > slop) {
                direction = y > turningPoint ? 1 : -1;
                segmentStart = turningPoint;
                turningPoint = y;
            }
        } else if ((y - turningPoint) * static_cast<float>(direction) >= 0.0f) {
            turningPoint = y;
        } else if (std::fabs(y - turningPoint) > slop) {
            segmentStart = turningPoint;
            direction = -direction;
            turningPoint = y;
        }
    }

    bool Motion::stopped(std::int64_t now) const noexcept {
        // Wraps like Java's long subtraction.
        return static_cast<std::int64_t>(static_cast<std::uint64_t>(now) - static_cast<std::uint64_t>(lastMotionTime)) >= 100;
    }

    int Motion::releaseDirection(float slop) const noexcept {
        return std::fabs(lastY - segmentStart) < 2.0f * slop ? 0 : direction;
    }

    bool canStart(float dx, float dy, float slop) noexcept {
        return std::fabs(dy) > slop && std::fabs(dy) > std::fabs(dx) * 1.35f;
    }

    float progress(float offsetY, float travel, bool startedCollapsed) noexcept {
        float const distance = startedCollapsed ? -offsetY : offsetY;
        return larger(0.0f, smaller(1.0f, distance / larger(1.0f, travel)));
    }

    bool shouldCommit(bool cancelled, float progress, float directedVelocity, float horizontalVelocity,
                      float minimumVelocity, float distance, float slop) noexcept {
        if (cancelled) return false;
        // A tiny high-speed contact cannot commit.
        if (distance >= slop * 2.0f && std::fabs(directedVelocity) >= minimumVelocity
            && std::fabs(directedVelocity) > std::fabs(horizontalVelocity) * 1.35f)
            return directedVelocity > 0.0f;
        return progress >= 0.5f;
    }

} // namespace XIME::Media::Swipe
