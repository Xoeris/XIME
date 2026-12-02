package xime.media.ui;

/**
 * Device-independent swipe decisions; coordinates and velocities are supplied in pixels. The logic is XIME's shared
 * C++ (native/media, Swipe.hpp).
 */
final class PlayerSwipePolicy {
    static {
        System.loadLibrary("xime_media_jni");
    }

    private PlayerSwipePolicy() {}

    /** Direction requires meaningful travel; stationary UP events cannot revive old velocity. */
    static final class RecentMotion {
        static { // creating a nested class does not initialize the outer one
            System.loadLibrary("xime_media_jni");
        }

        private final long state = nativeCreate();

        RecentMotion() {
            if (state == 0) throw new OutOfMemoryError("swipe state");
        }

        @Override
        @SuppressWarnings("deprecation") // java.lang.ref.Cleaner needs API 33
        protected void finalize() throws Throwable {
            try {
                nativeDestroy(state);
            } finally {
                super.finalize();
            }
        }

        void reset(float y, long time) {
            nativeReset(state, y, time);
        }

        void add(float y, long time, float slop) {
            nativeAdd(state, y, time, slop);
        }

        boolean isStopped(long now) {
            return nativeStopped(state, now);
        }

        /** The direction of the last movement, for the decision when the finger is lifted. A pause keeps it. */
        int releaseDirection(long now, float slop) {
            return nativeReleaseDirection(state, slop);
        }

        private native long nativeCreate();
        private native void nativeDestroy(long state);
        private native void nativeReset(long state, float y, long time);
        private native void nativeAdd(long state, float y, long time, float slop);
        private native boolean nativeStopped(long state, long now);
        private native int nativeReleaseDirection(long state, float slop);
    }

    static boolean canStart(float dx, float dy, float slop) {
        return nativeCanStart(dx, dy, slop);
    }

    static float progress(float offsetY, float travel, boolean startedCollapsed) {
        return nativeProgress(offsetY, travel, startedCollapsed);
    }

    static boolean shouldCommit(boolean cancelled, float progress, float directedVelocity,
            float horizontalVelocity, float minimumVelocity, float distance, float slop) {
        return nativeShouldCommit(cancelled, progress, directedVelocity, horizontalVelocity, minimumVelocity, distance,
                slop);
    }

    private static native boolean nativeCanStart(float dx, float dy, float slop);
    private static native float nativeProgress(float offsetY, float travel, boolean startedCollapsed);
    private static native boolean nativeShouldCommit(boolean cancelled, float progress, float directedVelocity,
            float horizontalVelocity, float minimumVelocity, float distance, float slop);
}
