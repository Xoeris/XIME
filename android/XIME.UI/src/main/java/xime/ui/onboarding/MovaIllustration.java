package xime.ui.onboarding;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;

import java.util.ArrayList;
import java.util.List;

/**
 * Brings MOVA's flat illustrations to life by bending parts of the picture on a mesh: breathing,
 * blinking, typing, walking and so on. Positions are fractions of each picture's width and height.
 * Motion stays small and slow, with no flashing.
 */
final class MovaIllustration {
    private static final int COLS = 56, ROWS = 72;

    /** One soft-edged area and how it moves right now. */
    private static final class Part {
        float u, v, ru, rv;      // centre and radius
        float dx, dy;            // shift, as a fraction of the picture width
        float pu, pv, angle;     // rotation in radians around a pivot
        float sx, sy;            // extra scale around the centre (0 = none)
    }

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final float[] mesh = new float[(COLS + 1) * (ROWS + 1) * 2];
    private final List<Part> parts = new ArrayList<>();

    /** Draws picture number {@code pose} (0-5) into a w by h box at time t, in seconds. */
    void draw(Canvas c, Bitmap bitmap, int pose, float w, float h, float t) {
        parts.clear();
        describe(pose, t);
        int i = 0;
        for (int row = 0; row <= ROWS; row++) {
            float v = row / (float) ROWS;
            for (int col = 0; col <= COLS; col++) {
                float u = col / (float) COLS;
                float x = u * w, y = v * h, ox = 0, oy = 0;
                for (Part p : parts) {
                    float du = (u - p.u) / p.ru, dv = (v - p.v) / p.rv;
                    float weight = falloff((float) Math.sqrt(du * du + dv * dv));
                    if (weight == 0f) continue;
                    ox += weight * (p.dx * w + p.sx * (x - p.u * w));
                    oy += weight * (p.dy * w + p.sy * (y - p.v * h));
                    if (p.angle != 0f) {
                        float rx = x - p.pu * w, ry = y - p.pv * h;
                        float cos = (float) Math.cos(p.angle), sin = (float) Math.sin(p.angle);
                        ox += weight * (rx * cos - ry * sin - rx);
                        oy += weight * (rx * sin + ry * cos - ry);
                    }
                }
                mesh[i++] = x + ox;
                mesh[i++] = y + oy;
            }
        }
        c.drawBitmapMesh(bitmap, COLS, ROWS, mesh, 0, null, 0, paint);
        if (pose == 5) rain(c, w, h, t);
    }

    /** 1 in the middle, fading smoothly to 0 at 1.35 radii. */
    private static float falloff(float d) {
        if (d <= .7f) return 1f;
        if (d >= 1.35f) return 0f;
        float k = (1.35f - d) / .65f;
        return k * k * (3f - 2f * k);
    }

    private Part part(float u, float v, float ru, float rv) {
        Part p = new Part();
        p.u = u;
        p.v = v;
        p.ru = ru;
        p.rv = rv;
        parts.add(p);
        return p;
    }

    private void move(float u, float v, float ru, float rv, float dx, float dy) {
        Part p = part(u, v, ru, rv);
        p.dx = dx;
        p.dy = dy;
    }

    private void turn(float u, float v, float ru, float rv, float pivotU, float pivotV, float angle) {
        Part p = part(u, v, ru, rv);
        p.pu = pivotU;
        p.pv = pivotV;
        p.angle = angle;
    }

    private void grow(float u, float v, float ru, float rv, float sx, float sy) {
        Part p = part(u, v, ru, rv);
        p.sx = sx;
        p.sy = sy;
    }

    private void sparkle(float u, float v, float t, float phase) {
        float s = .28f * wave(t, 1.8f, phase);
        grow(u, v, .045f, .05f, s, s);
    }

    /** A sine that completes one cycle every {@code period} seconds. */
    private static float wave(float t, float period, float phase) {
        return (float) Math.sin((t / period + phase) * Math.PI * 2);
    }

    /** 0 most of the time, rising to 1 for a quick blink every few seconds. */
    private static float blink(float t) {
        float cycle = (t + 2.2f) % 3.4f;
        return cycle < .22f ? (float) Math.sin(cycle / .22f * Math.PI) : 0f;
    }

    private void describe(int pose, float t) {
        float breath = wave(t, 3.6f, 0f);
        switch (pose) {
            case 0: { // portrait: breathes, tilts the head, blinks
                turn(.50f, .38f, .27f, .14f, .50f, .52f, .035f * wave(t, 5.2f, 0f));
                grow(.50f, .76f, .55f, .20f, .018f * breath, .006f * breath);
                float b = blink(t);
                grow(.375f, .402f, .062f, .017f, 0f, -.8f * b);
                grow(.570f, .402f, .062f, .017f, 0f, -.8f * b);
                break;
            }
            case 1: { // at the laptop: types, nods, the plant sways, sparkles twinkle
                move(.47f, .65f, .055f, .05f, 0f, .009f * wave(t, .42f, 0f));
                move(.57f, .70f, .075f, .05f, 0f, .009f * wave(t, .42f, .5f));
                turn(.57f, .25f, .13f, .17f, .58f, .45f, .04f * wave(t, 2.8f, 0f));
                turn(.16f, .52f, .09f, .11f, .17f, .68f, .09f * wave(t, 3.2f, 0f));
                sparkle(.285f, .45f, t, 0f);
                sparkle(.94f, .645f, t, .5f);
                break;
            }
            case 2: { // self-hug: sways the head, pats the shoulder, the bubble floats
                turn(.43f, .27f, .21f, .19f, .46f, .50f, .055f * wave(t, 4.2f, 0f));
                move(.72f, .60f, .13f, .09f, -.007f * wave(t, 1.4f, 0f), .009f * wave(t, 1.4f, 0f));
                move(.80f, .215f, .14f, .12f, 0f, .022f * wave(t, 2.6f, .25f));
                grow(.42f, .80f, .42f, .17f, .014f * breath, .006f * breath);
                sparkle(.19f, .29f, t, 0f);
                sparkle(.205f, .46f, t, .33f);
                sparkle(.686f, .395f, t, .66f);
                break;
            }
            case 3: { // target: reaches out, nods, the dart quivers
                turn(.41f, .49f, .10f, .08f, .25f, .56f, .07f * wave(t, 2.2f, 0f));
                turn(.28f, .47f, .08f, .08f, .28f, .55f, .06f * wave(t, 3.1f, .2f));
                float quiver = (float) Math.exp(-3f * (t % 3f)) * wave(t, .22f, 0f);
                turn(.545f, .31f, .075f, .065f, .60f, .33f, .22f * quiver);
                grow(.62f, .33f, .27f, .27f, .014f * wave(t, 3f, 0f), .014f * wave(t, 3f, 0f));
                sparkle(.365f, .255f, t, 0f);
                sparkle(.79f, .545f, t, .5f);
                break;
            }
            case 4: { // walking: legs step, body bounces, briefcase swings, clock hand ticks round
                float step = wave(t, 1.1f, 0f);
                turn(.34f, .83f, .13f, .13f, .44f, .62f, .11f * step);
                turn(.65f, .83f, .12f, .13f, .52f, .62f, -.11f * step);
                move(.45f, .43f, .20f, .20f, 0f, -.010f * Math.abs(step));
                turn(.68f, .70f, .10f, .09f, .67f, .60f, .12f * wave(t, 1.1f, .25f));
                turn(.57f, .27f, .075f, .055f, .495f, .35f, .10f * wave(t, 2f, 0f));
                sparkle(.75f, .17f, t, 0f);
                sparkle(.23f, .59f, t, .5f);
                break;
            }
            default: { // two moods: clouds drift, the sun swells, flowers sway, heads move
                move(.14f, .16f, .09f, .07f, .014f * wave(t, 4f, 0f), 0f);
                move(.37f, .13f, .08f, .07f, -.014f * wave(t, 4f, .2f), 0f);
                move(.12f, .35f, .07f, .06f, .010f * wave(t, 3.4f, .5f), 0f);
                float sun = .16f * wave(t, 2.4f, 0f);
                grow(.855f, .18f, .08f, .095f, sun, sun);
                move(.57f, .19f, .07f, .07f, .012f * wave(t, 5f, 0f), 0f);
                turn(.815f, .56f, .085f, .12f, .81f, .70f, .09f * wave(t, 2.2f, 0f));
                move(.25f, .39f, .12f, .15f, 0f, .006f * wave(t, 4.5f, 0f));
                turn(.75f, .39f, .12f, .15f, .75f, .55f, .045f * wave(t, 2.8f, 0f));
                break;
            }
        }
    }

    /** Gentle drops over the cloudy half of the last picture. */
    private void rain(Canvas c, float w, float h, float t) {
        paint.setColor(0xB0D6E4FF);
        paint.setStrokeWidth(w * .005f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        for (int i = 0; i < 12; i++) {
            float fall = (t * .38f + i * .37f) % 1f;
            float x = w * (.05f + ((i * 7) % 12) * .036f);
            float y = h * (.22f + fall * .22f);
            paint.setAlpha((int) (170 * Math.sin(fall * Math.PI)));
            c.drawLine(x, y, x - w * .005f, y + h * .022f, paint);
        }
        paint.setAlpha(255);
    }
}
