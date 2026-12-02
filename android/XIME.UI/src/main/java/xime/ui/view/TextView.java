package xime.ui.view;

import android.content.Context;
import android.text.TextUtils;
import android.util.AttributeSet;
import androidx.annotation.Nullable;
import androidx.appcompat.widget.AppCompatTextView;

public class TextView extends AppCompatTextView {
    public TextView(Context context) {
        super(context);
        init();
    }

    public TextView(Context context, @Nullable AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    public TextView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }

    private void init() {
        setSingleLine(true);
        setEllipsize(TextUtils.TruncateAt.MARQUEE);
        setMarqueeRepeatLimit(-1);
        // Marquee runs on a selected view. Never claim focus instead: Android then takes this label for the active
        // text input, and no real field on the screen can open the keyboard.
        setSelected(true);
    }


    @Override
    public boolean performClick() {
        return super.performClick();
    }
}
