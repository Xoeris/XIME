package xime.media.ui;

/** Device-independent decisions; coordinates and velocities are supplied in pixels. */
final class OriginalSwipePolicy {
    private OriginalSwipePolicy() {}

    /** Direction requires meaningful travel; stationary UP events cannot revive old velocity. */
    static final class RecentMotion {
        private float lastY, turningPoint, segmentStart;
        private int direction;
        private long lastMotionTime;
        void reset(float y, long time) {
            lastY = turningPoint = segmentStart = y;
            direction = 0;
            lastMotionTime = time;
        }
        void add(float y, long time, float slop) {
            if (Math.abs(y - lastY) >= 0.5f) lastMotionTime = time;
            lastY = y;
            if (direction == 0) {
                if (Math.abs(y - turningPoint) > slop) {
                    direction = y > turningPoint ? 1 : -1;
                    segmentStart = turningPoint;
                    turningPoint = y;
                }
            } else if ((y - turningPoint) * direction >= 0f) {
                turningPoint = y;
            } else if (Math.abs(y - turningPoint) > slop) {
                segmentStart = turningPoint;
                direction = -direction;
                turningPoint = y;
            }
        }
        boolean isStopped(long now) { return now - lastMotionTime >= 100; }
        /**
         * The direction of the last movement, for the decision when the
         * finger is lifted.
         *
         * <p>A pause before lifting does not change the direction. The
         * direction is what says whether the gesture was reversed on the
         * way, and that is still true after the finger has come to rest. Only
         * the speed goes stale when the finger stops, and that is handled
         * where the speed is used.
         */
        int releaseDirection(long now, float slop) {
            return Math.abs(lastY - segmentStart) < 2f * slop ? 0 : direction;
        }
    }

    static boolean canStart(float dx, float dy, float slop) {
        return Math.abs(dy) > slop && Math.abs(dy) > Math.abs(dx) * 1.35f;
    }

    static float progress(float offsetY, float travel, boolean startedCollapsed) {
        float distance = startedCollapsed ? -offsetY : offsetY;
        return Math.max(0f, Math.min(1f, distance / Math.max(1f, travel)));
    }

    static boolean shouldCommit(boolean cancelled, float progress, float directedVelocity,
            float horizontalVelocity, float minimumVelocity, float distance, float slop) {
        if (cancelled) return false;
        // A tiny high-speed contact cannot commit. A deliberate reverse flick cancels.
        if (distance >= slop * 2f && Math.abs(directedVelocity) >= minimumVelocity
                && Math.abs(directedVelocity) > Math.abs(horizontalVelocity) * 1.35f) {
            return directedVelocity > 0f;
        }
        return progress >= 0.5f;
    }
}
