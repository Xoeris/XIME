package xime.animation;

import android.app.Activity;
import android.view.MotionEvent;
import android.view.View;
import android.view.VelocityTracker;
import android.view.ViewConfiguration;
import android.view.animation.DecelerateInterpolator;

/**
 * Downward swipe-to-dismiss behavior for full-screen image and video viewers.
 * Feed every Activity touch event to {@link #onTouchEvent(MotionEvent)} from
 * dispatchTouchEvent. When CardMorpher is active, the swipe scrubs its reverse
 * morph directly; otherwise the viewer follows the finger and exits normally.
 */
public final class SwipeDismissMorph {
    private final Activity activity;
    private final View gestureRegion;
    private final Runnable dismissAction;
    private final int touchSlop;
    private final float density;
    private VelocityTracker velocityTracker;
    private float downRawX;
    private float downRawY;
    private float dragX;
    private float dragDistance;
    private boolean tracking;
    private boolean dragging;
    private boolean morphActive;

    public SwipeDismissMorph(Activity activity, View gestureRegion, Runnable dismissAction) {
        this.activity = activity;
        this.gestureRegion = gestureRegion;
        this.dismissAction = dismissAction;
        this.touchSlop = ViewConfiguration.get(activity).getScaledTouchSlop();
        this.density = activity.getResources().getDisplayMetrics().density;
    }

    /** Returns true once a downward drag has taken ownership of the touch stream. */
    public boolean onTouchEvent(MotionEvent event) {
        if (event == null || gestureRegion == null) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                tracking = isInsideGestureRegion(event.getRawX(), event.getRawY());
                dragging = false;
                dragX = 0f;
                dragDistance = 0f;
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                recycleVelocityTracker();
                if (tracking) {
                    velocityTracker = VelocityTracker.obtain();
                    velocityTracker.addMovement(event);
                }
                return false;
            case MotionEvent.ACTION_POINTER_DOWN:
                if (!dragging) cancelTracking();
                return dragging;
            case MotionEvent.ACTION_MOVE:
                if (!tracking && !dragging) return false;
                if (velocityTracker != null) velocityTracker.addMovement(event);
                float dx = event.getRawX() - downRawX;
                float dy = event.getRawY() - downRawY;
                if (!dragging) {
                    if (dy < -touchSlop || (Math.abs(dx) > touchSlop && Math.abs(dx) > dy)) {
                        cancelTracking();
                        return false;
                    }
                    // Keep horizontal-only gestures for the image pager, while
                    // allowing a diagonal pull to pan the morph on both axes.
                    if (dy <= touchSlop || dy < Math.abs(dx) * 0.35f) return false;
                    morphActive = CardMorpher.isActive(activity);
                    if (morphActive && !CardMorpher.beginInteractiveDismiss(activity)) {
                        cancelTracking();
                        return false;
                    }
                    dragging = true;
                }
                dragX = dx;
                dragDistance = Math.max(0f, dy);
                applyDrag(dragX, dragDistance);
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (!dragging) {
                    cancelTracking();
                    return false;
                }
                if (velocityTracker != null) velocityTracker.addMovement(event);
                boolean commit = event.getActionMasked() == MotionEvent.ACTION_UP && shouldDismiss();
                finishGesture(commit);
                return true;
            default:
                return dragging;
        }
    }

    private void applyDrag(float horizontal, float distance) {
        float height = Math.max(1f, gestureRegion.getHeight());
        float progress = Math.max(0.04f, 1f - distance / (height * 0.82f));
        if (morphActive) {
            CardMorpher.updateInteractiveDismiss(activity, progress, horizontal, distance);
            return;
        }
        float scale = 1f - Math.min(0.14f, distance / height * 0.14f);
        gestureRegion.setTranslationX(horizontal);
        gestureRegion.setTranslationY(distance);
        gestureRegion.setScaleX(scale);
        gestureRegion.setScaleY(scale);
        gestureRegion.setAlpha(1f - Math.min(0.28f, distance / height * 0.28f));
    }

    private boolean shouldDismiss() {
        float height = Math.max(1f, gestureRegion.getHeight());
        float velocityY = 0f;
        if (velocityTracker != null) {
            velocityTracker.computeCurrentVelocity(1000);
            velocityY = velocityTracker.getYVelocity();
        }
        return dragDistance > height * 0.18f
                || (dragDistance > 56f * density && velocityY > 900f);
    }

    private void finishGesture(boolean commit) {
        tracking = false;
        dragging = false;
        recycleVelocityTracker();
        if (commit) {
            if (!morphActive) {
                gestureRegion.animate().translationX(dragX).translationY(gestureRegion.getHeight())
                        .scaleX(0.88f).scaleY(0.88f).alpha(0f).setDuration(150)
                        .setInterpolator(new DecelerateInterpolator()).withEndAction(dismissAction).start();
            } else {
                dismissAction.run();
            }
        } else if (morphActive) {
            CardMorpher.cancelInteractiveDismiss(activity);
        } else {
            gestureRegion.animate().translationX(0f).translationY(0f).scaleX(1f).scaleY(1f).alpha(1f)
                    .setDuration(220).setInterpolator(new DecelerateInterpolator()).start();
        }
        morphActive = false;
    }

    private boolean isInsideGestureRegion(float rawX, float rawY) {
        if (gestureRegion.getVisibility() != View.VISIBLE || gestureRegion.getWidth() == 0
                || gestureRegion.getHeight() == 0) return false;
        int[] location = new int[2];
        gestureRegion.getLocationOnScreen(location);
        return rawX >= location[0] && rawX <= location[0] + gestureRegion.getWidth()
                && rawY >= location[1] && rawY <= location[1] + gestureRegion.getHeight();
    }

    private void cancelTracking() {
        tracking = false;
        recycleVelocityTracker();
    }

    private void recycleVelocityTracker() {
        if (velocityTracker != null) {
            velocityTracker.recycle();
            velocityTracker = null;
        }
    }
}
