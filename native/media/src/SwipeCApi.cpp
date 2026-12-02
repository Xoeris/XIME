#include <XIME/xime_media.h>

#include <XIME/Media/Swipe.hpp>

namespace Swipe = XIME::Media::Swipe;

namespace {
    Swipe::Motion load(xime_swipe_motion const& m) {
        return {m.last_y, m.turning_point, m.segment_start, m.direction, m.last_motion_time};
    }
    void store(Swipe::Motion const& m, xime_swipe_motion& out) {
        out = {m.lastY, m.turningPoint, m.segmentStart, m.direction, m.lastMotionTime};
    }
}

extern "C" {

void XIME_CALL xime_swipe_reset(xime_swipe_motion* motion, float y, int64_t time_ms) noexcept {
    if (!motion) return;
    Swipe::Motion m;
    m.reset(y, time_ms);
    store(m, *motion);
}

void XIME_CALL xime_swipe_add(xime_swipe_motion* motion, float y, int64_t time_ms, float slop) noexcept {
    if (!motion) return;
    Swipe::Motion m = load(*motion);
    m.add(y, time_ms, slop);
    store(m, *motion);
}

int32_t XIME_CALL xime_swipe_stopped(const xime_swipe_motion* motion, int64_t now_ms) noexcept {
    return motion && load(*motion).stopped(now_ms);
}

int32_t XIME_CALL xime_swipe_release_direction(const xime_swipe_motion* motion, float slop) noexcept {
    return motion ? load(*motion).releaseDirection(slop) : 0;
}

int32_t XIME_CALL xime_swipe_can_start(float dx, float dy, float slop) noexcept { return Swipe::canStart(dx, dy, slop); }

float XIME_CALL xime_swipe_progress(float offset_y, float travel, int32_t started_collapsed) noexcept {
    return Swipe::progress(offset_y, travel, started_collapsed != 0);
}

int32_t XIME_CALL xime_swipe_should_commit(int32_t cancelled, float progress, float directed_velocity,
                                           float horizontal_velocity, float minimum_velocity, float distance,
                                           float slop) noexcept {
    return Swipe::shouldCommit(cancelled != 0, progress, directed_velocity, horizontal_velocity, minimum_velocity,
                               distance, slop);
}

}  // extern "C"
