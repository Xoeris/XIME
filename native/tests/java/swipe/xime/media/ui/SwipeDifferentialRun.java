package xime.media.ui;

import java.util.Random;

/** Runs the same random gestures on the C++ backed swipe policy and a copy of the original Java, and compares them. */
public final class SwipeDifferentialRun {
    private static Random random;

    private static float value(float slop) {
        switch (random.nextInt(10)) {
            case 0: {
                float[] odd = {0f, -0f, Float.NaN, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.MIN_VALUE,
                    Float.MAX_VALUE, -Float.MAX_VALUE, 0.5f, -0.5f, 0.49999997f, 1f};
                return odd[random.nextInt(odd.length)];
            }
            // Exactly on the thresholds the decisions use.
            case 1: case 2: return (random.nextInt(9) - 4) * slop * (random.nextBoolean() ? 1f : 1.35f);
            case 3: return Math.nextUp((random.nextInt(9) - 4) * slop);
            case 4: return random.nextInt(21) - 10;
            default: return (random.nextFloat() - 0.5f) * (random.nextBoolean() ? 40f : 4000f);
        }
    }

    public static void main(String[] args) {
        try {
            run();
        } catch (Throwable failure) {
            System.out.println("FAILED: " + failure);
            System.exit(1);
        }
    }

    private static void run() {
        int gestures = 100000;
        long steps = 0, commits = 0;
        for (int seed = 0; seed < gestures; seed++) {
            random = new Random(seed);
            float slop = random.nextInt(8) == 0 ? value(8f) : 1 + random.nextInt(30);
            OriginalSwipePolicy.RecentMotion before = new OriginalSwipePolicy.RecentMotion();
            PlayerSwipePolicy.RecentMotion after = new PlayerSwipePolicy.RecentMotion();
            long time = random.nextInt(20) == 0 ? Long.MAX_VALUE - random.nextInt(300) : random.nextInt(100000);
            float y = value(slop);
            if (random.nextInt(10) != 0) { // sometimes used before the first reset
                before.reset(y, time);
                after.reset(y, time);
            }
            for (int i = 0; i < 40; i++, steps++) {
                time += random.nextInt(60);
                switch (random.nextInt(6)) {
                    case 0: y = value(slop); break;
                    case 1: break;
                    case 2: y += random.nextBoolean() ? 0.5f : -0.4999f; break;
                    default: y += (random.nextBoolean() ? 1 : -1) * random.nextFloat() * slop * 1.5f;
                }
                if (random.nextInt(60) == 0) {
                    before.reset(y, time);
                    after.reset(y, time);
                }
                before.add(y, time, slop);
                after.add(y, time, slop);
                long now = time + random.nextInt(250) - 20;
                same(before.isStopped(now), after.isStopped(now), "stopped", seed);
                same(before.releaseDirection(now, slop), after.releaseDirection(now, slop), "direction", seed);
                float a = value(slop), b = value(slop), c = value(slop), d = value(slop), e = value(slop), f = value(slop);
                boolean flag = random.nextInt(4) == 0;
                same(OriginalSwipePolicy.canStart(a, b, slop), PlayerSwipePolicy.canStart(a, b, slop), "canStart", seed);
                float p = OriginalSwipePolicy.progress(a, b, flag), q = PlayerSwipePolicy.progress(a, b, flag);
                same(Float.floatToIntBits(p), Float.floatToIntBits(q), "progress " + a + " " + b + " " + p + " " + q, seed);
                float amount = random.nextBoolean() ? random.nextFloat() : c;
                boolean x = OriginalSwipePolicy.shouldCommit(flag, amount, a, d, e, f, slop);
                same(x, PlayerSwipePolicy.shouldCommit(flag, amount, a, d, e, f, slop), "commit", seed);
                if (x) commits++;
            }
            if (seed % 20000 == 0) System.gc(); // lets states be finalized while others run
        }
        System.out.println("Swipe policy matches the original: " + gestures + " gestures, " + steps + " steps, " + commits
                + " commits");
    }

    private static void same(Object expected, Object actual, String what, int seed) {
        if (!expected.equals(actual))
            throw new AssertionError("seed " + seed + " " + what + ": expected " + expected + " got " + actual);
    }
}
