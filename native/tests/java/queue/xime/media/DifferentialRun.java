package xime.media;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

public final class DifferentialRun {
    private static final int SEEDS = 4000, STEPS = 150;

    public static void main(String[] args) throws Exception {
        // Collections.shuffle(list) draws from this private generator; seeding it makes the original reproducible.
        Field shared = Collections.class.getDeclaredField("r");
        shared.setAccessible(true);

        Metadata[] pool = new Metadata[12];
        for (int i = 0; i < pool.length; i++) pool[i] = new Metadata("t" + i);

        long checks = 0, shuffles = 0;
        for (int seed = 0; seed < SEEDS; seed++) {
            Random random = new Random(seed);
            long shuffleSeed = seed * 7919L - 12345;
            shared.set(null, new Random(shuffleSeed));
            OriginalQueue before = new OriginalQueue();
            Queue after = new Queue(shuffleSeed);
            List<Metadata> liveBefore = before.getActiveQueue(), liveAfter = after.getActiveQueue();
            StringBuilder history = new StringBuilder("seed " + seed + ":");

            for (int step = 0; step < STEPS; step++) {
                int op = random.nextInt(16);
                int a = random.nextInt(60) - 3, b = random.nextInt(60) - 3;
                if (random.nextBoolean()) {
                    a %= 8;
                    b %= 8;
                }
                history.append(' ').append(op).append('(').append(a).append(',').append(b).append(')');
                Object x = null, y = null;
                switch (op) {
                    case 0: {
                        // Short and long lists, with duplicates, nulls, and sizes on both sides of powers of two.
                        List<Metadata> list = null;
                        if (random.nextInt(8) != 0) {
                            list = new ArrayList<>();
                            int size = random.nextInt(random.nextBoolean() ? 6 : 50);
                            for (int i = 0; i < size; i++)
                                list.add(random.nextInt(10) == 0 ? null : pool[random.nextInt(pool.length)]);
                        }
                        String name = random.nextBoolean() ? "mix" : null;
                        if (list != null && random.nextInt(5) == 0) {
                            before.setPlaylist(list);
                            after.setPlaylist(list);
                        } else {
                            before.setPlaylist(list, name);
                            after.setPlaylist(list, name);
                        }
                        break;
                    }
                    case 1: {
                        boolean on = random.nextBoolean();
                        before.setShuffle(on);
                        after.setShuffle(on);
                        if (on) shuffles++;
                        break;
                    }
                    case 2: {
                        boolean on = random.nextBoolean();
                        before.setShuffleEnabledSilently(on);
                        after.setShuffleEnabledSilently(on);
                        break;
                    }
                    case 3: {
                        int mode = random.nextInt(4);
                        OriginalQueue.RepeatMode m = mode == 3 ? null : OriginalQueue.RepeatMode.values()[mode];
                        Queue.RepeatMode n = mode == 3 ? null : Queue.RepeatMode.values()[mode];
                        if (random.nextBoolean()) {
                            before.setRepeatMode(m);
                            after.setRepeatMode(n);
                        } else {
                            before.setRepeatModeSilently(m);
                            after.setRepeatModeSilently(n);
                        }
                        break;
                    }
                    case 4: before.jumpTo(a); after.jumpTo(a); break;
                    case 5: case 6: x = before.next(); y = after.next(); break;
                    case 7: case 8: x = before.previous(); y = after.previous(); break;
                    case 9: x = before.peekNext(); y = after.peekNext(); break;
                    case 10: x = before.peekPrevious(); y = after.peekPrevious(); break;
                    case 11: before.remove(a); after.remove(a); break;
                    case 12: case 13: before.move(a, b); after.move(a, b); break;
                    case 14: {
                        // A playlist built from the queue's own live view.
                        before.setPlaylist(before.getActiveQueue(), "again");
                        after.setPlaylist(after.getActiveQueue(), "again");
                        break;
                    }
                    default: {
                        Playlist playlist = null;
                        if (random.nextBoolean()) break;
                        before.setPlaylist(playlist);
                        after.setPlaylist(playlist);
                    }
                }
                check(x == y, "returned item " + x + " / " + y, history);
                check(before.getCurrentIndex() == after.getCurrentIndex(),
                        "index " + before.getCurrentIndex() + " / " + after.getCurrentIndex(), history);
                check(before.getCurrentItem() == after.getCurrentItem(), "current item", history);
                same(liveBefore, liveAfter, history);
                check(before.isShuffleEnabled() == after.isShuffleEnabled(), "shuffle flag", history);
                check(String.valueOf(before.getRepeatMode()).equals(String.valueOf(after.getRepeatMode())), "repeat", history);
                check(before.getPlaylistName().equals(after.getPlaylistName()), "name", history);
                check(before.getQueueSignal().emissions == after.getQueueSignal().emissions, "signal count", history);
                checks++;
            }
            if (seed % 500 == 0) System.gc(); // lets queues be finalized while others run
        }
        System.out.println("Queue matches the original: " + checks + " steps, " + SEEDS + " seeds, " + shuffles + " shuffles");
    }

    private static void same(List<Metadata> a, List<Metadata> b, StringBuilder history) {
        check(a.size() == b.size(), "size " + a + " / " + b, history);
        for (int i = 0; i < a.size(); i++) check(a.get(i) == b.get(i), "order " + a + " / " + b, history);
    }

    private static void check(boolean ok, String what, StringBuilder history) {
        if (!ok) throw new AssertionError(what + "\n" + history);
    }
}
