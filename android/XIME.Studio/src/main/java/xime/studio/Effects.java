package xime.studio;

import hlib.imaging.Transition;

/** The transition from the item before, and the In and Out effects of one item. HLIB.Transition runs them. */
public final class Effects {
    public static final Effects NONE = new Effects(0, 0, 0, 0, 0, 0);

    public final int between;
    public final int betweenMs;
    public final int in;
    public final int inMs;
    public final int out;
    public final int outMs;

    public Effects(int between, int betweenMs, int in, int inMs, int out, int outMs) {
        this.between = between;
        this.betweenMs = betweenMs;
        this.in = in;
        this.inMs = inMs;
        this.out = out;
        this.outMs = outMs;
    }

    /** What runs at one moment. */
    public static final class Phase {
        public final int role;
        public final int effect;
        public final float progress;

        Phase(int role, int effect, float progress) {
            this.role = role;
            this.effect = effect;
            this.progress = progress;
        }
    }

    /**
     * The effect running {@code offsetMs} into an item of {@code lengthMs}, or null. {@code next} is the transition of
     * the item after this one (0 for none).
     */
    public Phase at(long offsetMs, long lengthMs, long prevLengthMs, int next, long nextLengthMs) {
        if (between == 0 && in == 0 && out == 0 && next == 0) return null;
        float[] result = new float[2];
        int role = Transition.at(offsetMs, lengthMs, between, prevLengthMs, in, inMs, out, outMs, next, nextLengthMs,
                result);
        return role == Transition.ROLE_NONE ? null : new Phase(role, (int) result[0], result[1]);
    }
}
