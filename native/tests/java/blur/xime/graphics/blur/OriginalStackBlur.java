package xime.graphics.blur;

import android.graphics.Bitmap;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** The Java stack blur that native/blur replaced, kept to compare against. */
final class OriginalStackBlur {
    private static final int PARALLEL_THRESHOLD_PIXELS = 96 * 96;
    private static final int BLUR_WORKER_COUNT = Math.max(1, Runtime.getRuntime().availableProcessors() - 1);
    private static final ExecutorService BLUR_EXECUTOR = BLUR_WORKER_COUNT > 1
            ? Executors.newFixedThreadPool(BLUR_WORKER_COUNT, r -> { Thread t = new Thread(r); t.setDaemon(true); return t; })
            : null;
    private static final ThreadLocal<int[]> threadStack = new ThreadLocal<>();
    private static final ThreadLocal<int[]> threadVmin = new ThreadLocal<>();

    static void blur(Bitmap bitmap, int radius) {
        int r = Math.min(radius, 25), w = bitmap.getWidth(), h = bitmap.getHeight(), wh = w * h;
        int[] pix = new int[wh];
        bitmap.getPixels(pix, 0, w, 0, 0, w, h);
        int div = r + r + 1, divsum = (div + 1) >> 1, divsum2 = divsum * divsum;
        int[] dv = new int[divsum2 * 256];
        for (int i = 0; i < dv.length; i++) dv[i] = i / divsum2;
        runStackBlur(pix, w, h, r, new int[wh], new int[wh], new int[wh], dv, div);
        bitmap.setPixels(pix, 0, w, 0, 0, w, h);
    }

    private static void runStackBlur(int[] pix, int w, int h, int radius, int[] r, int[] g, int[] b, int[] dv, int div) {
        int wh = w * h;
        boolean parallel = BLUR_EXECUTOR != null && wh >= PARALLEL_THRESHOLD_PIXELS;

        if (!parallel) {
            int[] stack = new int[div * 3];
            int[] vmin = new int[Math.max(w, h)];
            horizontalPass(pix, w, h, radius, r, g, b, dv, div, 0, h, stack, vmin);
            verticalPass(pix, w, h, radius, r, g, b, dv, div, 0, w, stack, vmin);
            return;
        }

        int workers = Math.min(BLUR_WORKER_COUNT, Math.max(1, h));
        runChunked(workers, h, (start, end, latch) -> {
            int[] stack = obtainThreadStack(div * 3);
            int[] vmin = obtainThreadVmin(Math.max(w, h));
            try {
                horizontalPass(pix, w, h, radius, r, g, b, dv, div, start, end, stack, vmin);
            } finally {
                latch.countDown();
            }
        });

        int colWorkers = Math.min(BLUR_WORKER_COUNT, Math.max(1, w));
        runChunked(colWorkers, w, (start, end, latch) -> {
            int[] stack = obtainThreadStack(div * 3);
            int[] vmin = obtainThreadVmin(Math.max(w, h));
            try {
                verticalPass(pix, w, h, radius, r, g, b, dv, div, start, end, stack, vmin);
            } finally {
                latch.countDown();
            }
        });
    }

    private interface ChunkTask {
        void run(int start, int end, CountDownLatch latch);
    }

    /**
     * Splits [0, total) into {@code workers} contiguous chunks, submits one task per chunk
     * to {@link #BLUR_EXECUTOR}, and blocks the calling (UI) thread until all finish. This
     * runs on the UI thread by design - Canvas/Bitmap capture that feeds the blur already
     * has to happen there, so the wait here is the real end-to-end latency, kept as short
     * as the worker count allows.
     */
    private static void runChunked(int workers, int total, ChunkTask task) {
        if (workers <= 1) {
            task.run(0, total, new CountDownLatch(1));
            return;
        }

        CountDownLatch latch = new CountDownLatch(workers);
        int chunkSize = (total + workers - 1) / workers;
        for (int i = 0; i < workers; i++) {
            int start = i * chunkSize;
            int end = Math.min(total, start + chunkSize);
            if (start >= end) {
                latch.countDown();
                continue;
            }
            BLUR_EXECUTOR.execute(() -> task.run(start, end, latch));
        }
        try {
            latch.await();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private static int[] obtainThreadStack(int size) {
        int[] s = threadStack.get();
        if (s == null || s.length < size) {
            s = new int[size];
            threadStack.set(s);
        }
        return s;
    }

    private static int[] obtainThreadVmin(int size) {
        int[] v = threadVmin.get();
        if (v == null || v.length < size) {
            v = new int[size];
            threadVmin.set(v);
        }
        return v;
    }

    /**
     * Horizontal (row) pass restricted to rows [yStart, yEnd). Reads only from {@code pix}
     * (untouched by any pass this call) and writes only into {@code r/g/b} at row indices
     * within its own range - safe to run concurrently with other row ranges.
     */
    private static void horizontalPass(int[] pix, int w, int h, int radius, int[] r, int[] g, int[] b, int[] dv, int div, int yStart, int yEnd, int[] stack, int[] vmin) {
        int wm = w - 1;
        int r1 = radius + 1;

        // vmin[x] depends only on x/radius/wm, not on y, so it's computed once up front
        // rather than gated on "y == 0" - correct regardless of which row chunk runs first.
        for (int x = 0; x < w; x++) {
            vmin[x] = Math.min(x + radius + 1, wm);
        }

        for (int y = yStart; y < yEnd; y++) {
            int yi = y * w;
            int yw = yi;
            int rsum = 0, gsum = 0, bsum = 0;
            int rinsum = 0, ginsum = 0, binsum = 0, routsum = 0, goutsum = 0, boutsum = 0;

            for (int i = -radius; i <= radius; i++) {
                int p = pix[yi + Math.min(wm, Math.max(i, 0))];
                int stackIdx = (i + radius) * 3;
                stack[stackIdx] = (p & 0xff0000) >> 16;
                stack[stackIdx + 1] = (p & 0xff00) >> 8;
                stack[stackIdx + 2] = (p & 0xff);

                int rbs = r1 - Math.abs(i);
                rsum += stack[stackIdx] * rbs;
                gsum += stack[stackIdx + 1] * rbs;
                bsum += stack[stackIdx + 2] * rbs;

                if (i > 0) {
                    rinsum += stack[stackIdx];
                    ginsum += stack[stackIdx + 1];
                    binsum += stack[stackIdx + 2];
                } else {
                    routsum += stack[stackIdx];
                    goutsum += stack[stackIdx + 1];
                    boutsum += stack[stackIdx + 2];
                }
            }

            int stackpointer = radius;
            int rowIdx = yi;
            for (int x = 0; x < w; x++) {
                r[rowIdx] = dv[rsum];
                g[rowIdx] = dv[gsum];
                b[rowIdx] = dv[bsum];

                rsum -= routsum;
                gsum -= goutsum;
                bsum -= boutsum;

                int stackstart = stackpointer - radius + div;
                int sirIdx = (stackstart % div) * 3;

                routsum -= stack[sirIdx];
                goutsum -= stack[sirIdx + 1];
                boutsum -= stack[sirIdx + 2];

                int p = pix[yw + vmin[x]];

                stack[sirIdx] = (p & 0xff0000) >> 16;
                stack[sirIdx + 1] = (p & 0xff00) >> 8;
                stack[sirIdx + 2] = (p & 0xff);

                rinsum += stack[sirIdx];
                ginsum += stack[sirIdx + 1];
                binsum += stack[sirIdx + 2];

                rsum += rinsum;
                gsum += ginsum;
                bsum += binsum;

                stackpointer = (stackpointer + 1) % div;
                sirIdx = stackpointer * 3;

                routsum += stack[sirIdx];
                goutsum += stack[sirIdx + 1];
                boutsum += stack[sirIdx + 2];

                rinsum -= stack[sirIdx];
                ginsum -= stack[sirIdx + 1];
                binsum -= stack[sirIdx + 2];

                rowIdx++;
            }
        }
    }

    /**
     * Vertical (column) pass restricted to columns [xStart, xEnd). Reads only from the
     * fully-populated {@code r/g/b} buffers (written by every horizontal-pass chunk before
     * this method is ever called - enforced by the latch barrier in {@link #runStackBlur})
     * and writes only into {@code pix} at column indices within its own range - safe to run
     * concurrently with other column ranges.
     */
    private static void verticalPass(int[] pix, int w, int h, int radius, int[] r, int[] g, int[] b, int[] dv, int div, int xStart, int xEnd, int[] stack, int[] vmin) {
        int hm = h - 1;
        int r1 = radius + 1;

        // vmin[y] depends only on y/radius/hm/w, not on x - computed once up front.
        for (int y = 0; y < h; y++) {
            vmin[y] = Math.min(y + r1, hm) * w;
        }

        for (int x = xStart; x < xEnd; x++) {
            int rsum = 0, gsum = 0, bsum = 0;
            int rinsum = 0, ginsum = 0, binsum = 0, routsum = 0, goutsum = 0, boutsum = 0;
            int yp = -radius * w;

            for (int i = -radius; i <= radius; i++) {
                int yi = Math.max(0, yp) + x;
                int stackIdx = (i + radius) * 3;
                stack[stackIdx] = r[yi];
                stack[stackIdx + 1] = g[yi];
                stack[stackIdx + 2] = b[yi];

                int rbs = r1 - Math.abs(i);
                rsum += r[yi] * rbs;
                gsum += g[yi] * rbs;
                bsum += b[yi] * rbs;

                if (i > 0) {
                    rinsum += stack[stackIdx];
                    ginsum += stack[stackIdx + 1];
                    binsum += stack[stackIdx + 2];
                } else {
                    routsum += stack[stackIdx];
                    goutsum += stack[stackIdx + 1];
                    boutsum += stack[stackIdx + 2];
                }

                if (i < hm) yp += w;
            }

            int yi = x;
            int stackpointer = radius;
            for (int y = 0; y < h; y++) {
                pix[yi] = (pix[yi] & 0xff000000) | (dv[rsum] << 16) | (dv[gsum] << 8) | dv[bsum];

                rsum -= routsum;
                gsum -= goutsum;
                bsum -= boutsum;

                int stackstart = stackpointer - radius + div;
                int sirIdx = (stackstart % div) * 3;

                routsum -= stack[sirIdx];
                goutsum -= stack[sirIdx + 1];
                boutsum -= stack[sirIdx + 2];

                int p = x + vmin[y];

                stack[sirIdx] = r[p];
                stack[sirIdx + 1] = g[p];
                stack[sirIdx + 2] = b[p];

                rinsum += stack[sirIdx];
                ginsum += stack[sirIdx + 1];
                binsum += stack[sirIdx + 2];

                rsum += rinsum;
                gsum += ginsum;
                bsum += binsum;

                stackpointer = (stackpointer + 1) % div;
                sirIdx = (stackpointer % div) * 3;

                routsum += stack[sirIdx];
                goutsum += stack[sirIdx + 1];
                boutsum += stack[sirIdx + 2];

                rinsum -= stack[sirIdx];
                ginsum -= stack[sirIdx + 1];
                binsum -= stack[sirIdx + 2];

                yi += w;
            }
        }
    }
}
