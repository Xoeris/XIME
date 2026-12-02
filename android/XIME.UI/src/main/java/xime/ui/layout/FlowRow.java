package xime.ui.layout;

import android.content.Context;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.widget.HorizontalScrollView;

/**
 * The sideways partner of {@link FlowLayout}: a horizontal scroll that hands drags past either end to its parent,
 * so a horizontal {@link ReflectLayout} can stretch. The framework class never does.
 */
public class FlowRow extends HorizontalScrollView {
    /** Screen x of this view's left edge when the finger went down; the parent moves it while stretching. */
    private float restingLeft;

    public FlowRow(Context context) {
        this(context, null);
    }

    public FlowRow(Context context, AttributeSet attrs) {
        super(context, attrs);
        setNestedScrollingEnabled(true);
        setOverScrollMode(OVER_SCROLL_NEVER);
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent event) {
        begin(event);
        return super.onInterceptTouchEvent(event);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        begin(event);
        // Measure the finger against the resting position, or the stretch would eat its own movement.
        MotionEvent steady = MotionEvent.obtain(event);
        steady.offsetLocation(event.getRawX() - restingLeft - event.getX(), 0);
        boolean handled = super.onTouchEvent(steady);
        steady.recycle();
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            stopNestedScroll();
        }
        return handled;
    }

    private void begin(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            restingLeft = event.getRawX() - event.getX();
            startNestedScroll(View.SCROLL_AXIS_HORIZONTAL);
        }
    }

    @Override
    protected boolean overScrollBy(int deltaX, int deltaY, int scrollX, int scrollY, int rangeX, int rangeY,
                                   int maxOverX, int maxOverY, boolean isTouchEvent) {
        if (isTouchEvent) {
            int[] used = new int[2];
            if (dispatchNestedPreScroll(deltaX, 0, used, null)) {
                deltaX -= used[0];
            }
            int beyond = beyondEnd(scrollX, deltaX, rangeX);
            if (beyond != 0) {
                dispatchNestedScroll(deltaX - beyond, 0, beyond, 0, null);
                deltaX -= beyond;
            }
        }
        return super.overScrollBy(deltaX, deltaY, scrollX, scrollY, rangeX, rangeY, maxOverX, maxOverY, isTouchEvent);
    }

    /** The part of a scroll step that falls outside 0..range, with its sign. */
    public static int beyondEnd(int scroll, int delta, int range) {
        int target = scroll + delta;
        return target < 0 ? target : target > range ? target - range : 0;
    }
}
