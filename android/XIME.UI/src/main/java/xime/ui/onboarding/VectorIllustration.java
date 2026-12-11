package xime.ui.onboarding;

import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;

import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;

import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.List;

import android.util.Xml;

/**
 * A layered SVG illustration whose groups move on their own. Each {@code <g data-anim="...">} holds
 * filled paths (absolute M, L, C and Z commands) and a list of motions separated by semicolons:
 * <pre>
 *   rot px py degrees period phase      swing around a pivot
 *   mov dx dy period phase              slide back and forth
 *   scl cx cy ax ay period phase        swell and shrink
 *   blink cx cy                         squash flat for a moment every few seconds
 *   spin px py period                   turn all the way round
 *   quiver px py degrees period phase   a shake that dies away, then repeats
 *   fall distance period phase          drift down while fading, like rain
 * </pre>
 * Every group is rasterised once at the size it is shown, so animating it costs one bitmap draw.
 */
final class VectorIllustration {

    private static final class Shape {
        final Path path;
        final int color;
        Shape(Path path, int color) {
            this.path = path;
            this.color = color;
        }
    }

    private static final class Group {
        final List<Shape> shapes = new ArrayList<>();
        final List<Group> children = new ArrayList<>();
        final List<String[]> motions = new ArrayList<>();
        Bitmap bitmap;
        float left, top; // where the bitmap sits, in view pixels
    }

    private final List<Group> groups = new ArrayList<>();
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint image = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private float width = 1, height = 1;
    private int builtWidth, builtHeight;

    /** Reads the raw resource; returns null if it cannot be read. */
    static VectorIllustration load(Resources resources, int id) {
        try (InputStream in = resources.openRawResource(id)) {
            VectorIllustration art = new VectorIllustration();
            art.parse(in);
            return art;
        } catch (IOException | XmlPullParserException | RuntimeException e) {
            android.util.Log.w("VectorIllustration", "Could not read illustration", e);
            return null;
        }
    }

    private void parse(InputStream in) throws IOException, XmlPullParserException {
        XmlPullParser xml = Xml.newPullParser();
        xml.setInput(in, "utf-8");
        List<Group> open = new ArrayList<>();
        for (int event = xml.next(); event != XmlPullParser.END_DOCUMENT; event = xml.next()) {
            if (event == XmlPullParser.START_TAG) {
                if ("svg".equals(xml.getName())) {
                    String[] box = xml.getAttributeValue(null, "viewBox").split(" ");
                    width = Float.parseFloat(box[2]);
                    height = Float.parseFloat(box[3]);
                } else if ("g".equals(xml.getName())) {
                    Group group = new Group();
                    String motions = xml.getAttributeValue(null, "data-anim");
                    if (motions != null && !motions.isEmpty()) {
                        for (String motion : motions.split(";")) group.motions.add(motion.split(" "));
                    }
                    (open.isEmpty() ? groups : open.get(open.size() - 1).children).add(group);
                    open.add(group);
                } else if ("path".equals(xml.getName()) && !open.isEmpty()) {
                    open.get(open.size() - 1).shapes.add(new Shape(path(xml.getAttributeValue(null, "d")),
                            Color.parseColor(xml.getAttributeValue(null, "fill"))));
                }
            } else if (event == XmlPullParser.END_TAG && "g".equals(xml.getName())) {
                open.remove(open.size() - 1);
            }
        }
    }

    private static Path path(String d) {
        Path path = new Path();
        int[] at = {0};
        int length = d.length();
        float[] v = new float[6];
        while (at[0] < length) {
            char command = d.charAt(at[0]);
            at[0] += 2;
            if (command == 'Z') {
                path.close();
                continue;
            }
            int count = command == 'C' ? 6 : 2;
            for (int i = 0; i < count; i++) v[i] = number(d, at);
            if (command == 'M') path.moveTo(v[0], v[1]);
            else if (command == 'L') path.lineTo(v[0], v[1]);
            else path.cubicTo(v[0], v[1], v[2], v[3], v[4], v[5]);
        }
        return path;
    }

    private static float number(String d, int[] at) {
        int end = d.indexOf(' ', at[0]);
        if (end < 0) end = d.length();
        float value = Float.parseFloat(d.substring(at[0], end));
        at[0] = end + 1;
        return value;
    }

    /** Draws into a w by h box at time t, in seconds. */
    void draw(Canvas c, float w, float h, float t) {
        int pw = Math.max(1, Math.round(w)), ph = Math.max(1, Math.round(h));
        if (pw != builtWidth || ph != builtHeight) {
            builtWidth = pw;
            builtHeight = ph;
            for (Group group : groups) rasterise(group, pw / width, ph / height);
        }
        c.save();
        c.scale(w / width, h / height);
        for (Group group : groups) draw(c, group, t, 1f);
        c.restore();
    }

    /** Frees the bitmaps; they are rebuilt on the next draw. */
    void release() {
        for (Group group : groups) release(group);
        builtWidth = builtHeight = 0;
    }

    private void release(Group group) {
        group.bitmap = null;
        for (Group child : group.children) release(child);
    }

    private void rasterise(Group group, float sx, float sy) {
        group.bitmap = null;
        if (!group.shapes.isEmpty()) {
            // Only as big as the part itself, so small parts such as eyes cost almost no memory.
            RectF all = new RectF(), one = new RectF();
            for (Shape shape : group.shapes) {
                shape.path.computeBounds(one, true);
                all.union(one);
            }
            group.left = (float) Math.floor(Math.max(0, all.left * sx - 1));
            group.top = (float) Math.floor(Math.max(0, all.top * sy - 1));
            int w = (int) Math.ceil(Math.min(builtWidth, all.right * sx + 1) - group.left);
            int h = (int) Math.ceil(Math.min(builtHeight, all.bottom * sy + 1) - group.top);
            group.bitmap = Bitmap.createBitmap(Math.max(1, w), Math.max(1, h), Bitmap.Config.ARGB_8888);
            Canvas c = new Canvas(group.bitmap);
            c.translate(-group.left, -group.top);
            c.scale(sx, sy);
            for (Shape shape : group.shapes) {
                fill.setColor(shape.color);
                c.drawPath(shape.path, fill);
            }
        }
        for (Group child : group.children) rasterise(child, sx, sy);
    }

    private void draw(Canvas c, Group group, float t, float alpha) {
        c.save();
        for (String[] m : group.motions) {
            switch (m[0]) {
                case "rot":
                    c.rotate(f(m, 3) * wave(t, f(m, 4), f(m, 5)), f(m, 1), f(m, 2));
                    break;
                case "mov":
                    float s = wave(t, f(m, 3), f(m, 4));
                    c.translate(f(m, 1) * s, f(m, 2) * s);
                    break;
                case "scl":
                    float k = wave(t, f(m, 5), f(m, 6));
                    c.scale(1 + f(m, 3) * k, 1 + f(m, 4) * k, f(m, 1), f(m, 2));
                    break;
                case "blink":
                    c.scale(1, 1 - .9f * blink(t), f(m, 1), f(m, 2));
                    break;
                case "spin":
                    c.rotate(360f * ((t / f(m, 3)) % 1f), f(m, 1), f(m, 2));
                    break;
                case "quiver":
                    float since = (t + f(m, 5) * f(m, 4)) % f(m, 4);
                    c.rotate(f(m, 3) * (float) Math.exp(-3f * since) * wave(since, .22f, 0f), f(m, 1), f(m, 2));
                    break;
                case "fall":
                    float fall = (t / f(m, 2) + f(m, 3)) % 1f;
                    c.translate(0, f(m, 1) * (fall - .3f));
                    alpha *= Math.min(1f, 1.6f * (float) Math.sin(fall * Math.PI));
                    break;
                default:
                    break;
            }
        }
        if (group.bitmap != null) {
            image.setAlpha(Math.round(255 * alpha));
            c.save();
            c.scale(width / builtWidth, height / builtHeight);
            c.drawBitmap(group.bitmap, group.left, group.top, image);
            c.restore();
        }
        for (Group child : group.children) draw(c, child, t, alpha);
        c.restore();
    }

    private static float f(String[] motion, int i) {
        return Float.parseFloat(motion[i]);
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
}
