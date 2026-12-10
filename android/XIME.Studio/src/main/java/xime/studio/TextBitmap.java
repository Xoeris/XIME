package xime.studio;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Typeface;
import android.text.Layout;
import android.text.StaticLayout;
import android.text.TextPaint;

/** Draws a title as a transparent bitmap for a {@link Placement.Sizing#PIXELS} layer. */
public final class TextBitmap {
    private static final float TEXT_SIZE = 84f;
    private static final int MAX_WIDTH = 1000;
    private static final int PADDING = 20;

    private TextBitmap() {
    }

    public static Bitmap render(String text, int color) {
        TextPaint paint = new TextPaint(TextPaint.ANTI_ALIAS_FLAG);
        paint.setTextSize(TEXT_SIZE);
        paint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        paint.setColor(color);
        // A dark shadow keeps light text readable on any picture, a light one does the same for black text.
        boolean dark = ((color >> 16 & 0xFF) + (color >> 8 & 0xFF) + (color & 0xFF)) < 150;
        paint.setShadowLayer(8f, 0f, 3f, dark ? 0xAAFFFFFF : 0xAA000000);
        String shown = text.isEmpty() ? " " : text;
        float widest = 1f;
        for (String line : shown.split("\n")) widest = Math.max(widest, paint.measureText(line));
        int width = (int) Math.min(MAX_WIDTH, Math.ceil(widest) + 2);
        StaticLayout layout = StaticLayout.Builder.obtain(shown, 0, shown.length(), paint, width)
                .setAlignment(Layout.Alignment.ALIGN_CENTER).build();
        Bitmap bitmap = Bitmap.createBitmap(width + PADDING * 2, layout.getHeight() + PADDING * 2,
                Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        canvas.translate(PADDING, PADDING);
        layout.draw(canvas);
        return bitmap;
    }
}
