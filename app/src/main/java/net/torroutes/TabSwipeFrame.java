package net.torroutes;

import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Insets;
import android.graphics.Rect;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.animation.PathInterpolator;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.Switch;

import java.util.function.Consumer;
import java.util.function.IntConsumer;
import java.util.function.IntPredicate;
import java.util.function.Predicate;
import java.util.function.Supplier;

/** Claims only deliberate horizontal gestures inside the page content. */
final class TabSwipeFrame extends FrameLayout {
    private static final float AXIS_RATIO = 1.4f;
    private static final int MAX_SNAPSHOT_PIXELS = 1_000_000;
    private static final PathInterpolator SETTLE_CURVE = new PathInterpolator(0.22f, 0.75f, 0.25f, 1f);

    private final IntPredicate canMove;
    private final IntConsumer move;
    private final Supplier<View> currentPage;
    private final Predicate<View> keepOutgoingPage;
    private final int touchSlop;
    private final float travel;
    private final float edge;
    private final int[] location = new int[2];
    private final Rect controlBounds = new Rect();
    private float downX;
    private float downY;
    private boolean tracking;
    private boolean captured;
    private int direction;
    private ValueAnimator settleAnimation;
    private View translatedPage;
    private ImageView outgoingSnapshot;
    private View outgoingPage;
    private int outgoingAccessibility;
    private int outgoingTop;
    private int outgoingLayoutHeight;

    TabSwipeFrame(Context context, IntPredicate canMove, IntConsumer move, Supplier<View> currentPage,
                 Predicate<View> keepOutgoingPage) {
        super(context);
        this.canMove = canMove;
        this.move = move;
        this.currentPage = currentPage;
        this.keepOutgoingPage = keepOutgoingPage;
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();
        float density = getResources().getDisplayMetrics().density;
        travel = Math.max(48 * density, touchSlop * 3f);
        edge = 24 * density;
    }

    boolean handleSwipe(MotionEvent event, Consumer<MotionEvent> cancelChildren) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                finishMotion();
                begin(event);
                return false;
            case MotionEvent.ACTION_MOVE:
                if (!captured && claimDirection(event)) {
                    captured = true;
                    MotionEvent cancel = MotionEvent.obtain(event);
                    try {
                        cancel.setAction(MotionEvent.ACTION_CANCEL);
                        cancelChildren.accept(cancel);
                    } finally {
                        cancel.recycle();
                    }
                }
                if (captured && direction != 0 && ValueAnimator.areAnimatorsEnabled()) {
                    dragPage(event.getRawX());
                }
                return captured;
            case MotionEvent.ACTION_UP:
                boolean handled = captured;
                int step = direction;
                float advance = (downX - event.getRawX()) * step;
                float vertical = Math.abs(event.getRawY() - downY);
                resetGesture();
                if (handled && step != 0 && advance >= travel && advance >= vertical * AXIS_RATIO && canMove.test(step)) {
                    finishSwipe(step);
                } else if (handled) {
                    settleBack();
                }
                return handled;
            case MotionEvent.ACTION_POINTER_DOWN:
                tracking = false;
                direction = 0;
                if (captured) settleBack();
                return captured;
            case MotionEvent.ACTION_CANCEL:
                boolean canceled = captured;
                resetGesture();
                if (canceled) settleBack();
                return canceled;
            default:
                return captured;
        }
    }

    private void begin(MotionEvent event) {
        downX = event.getRawX();
        downY = event.getRawY();
        getLocationOnScreen(location);
        float localX = downX - location[0];
        float localY = downY - location[1];
        WindowInsets insets = getRootWindowInsets();
        Insets gestures = insets == null ? Insets.NONE : insets.getSystemGestureInsets();
        float left = Math.max(edge, gestures.left);
        float right = Math.max(edge, gestures.right);
        tracking = localX >= left && localX <= getWidth() - right && localY >= 0 && localY < getHeight()
                && !hitsHorizontalControl(this, downX, downY);
    }

    private boolean claimDirection(MotionEvent event) {
        if (!tracking || event.getPointerCount() != 1) return false;
        if (direction != 0) return true;
        float dx = event.getRawX() - downX;
        float horizontal = Math.abs(dx);
        float vertical = Math.abs(event.getRawY() - downY);
        if (vertical > touchSlop && vertical >= horizontal) {
            tracking = false;
        } else if (horizontal >= touchSlop * 2f && horizontal >= vertical * AXIS_RATIO) {
            direction = dx < 0 ? 1 : -1;
        }
        return direction != 0;
    }

    private boolean hitsHorizontalControl(View view, float rawX, float rawY) {
        if (!view.isShown()) return false;
        boolean control = view instanceof EditText || view instanceof Switch;
        if (!(view instanceof ViewGroup) && !control) return false;
        if (!view.getLocalVisibleRect(controlBounds)) return false;
        view.getLocationOnScreen(location);
        if (!controlBounds.contains((int) (rawX - location[0]), (int) (rawY - location[1]))) return false;
        if (control) return true;
        ViewGroup group = (ViewGroup) view;
        for (int i = 0; i < group.getChildCount(); i++) {
            if (hitsHorizontalControl(group.getChildAt(i), rawX, rawY)) return true;
        }
        return false;
    }

    private void dragPage(float rawX) {
        View page = currentPage.get();
        float width = getWidth();
        if (page == null || width <= 0) return;
        translatedPage = page;
        float distance = Math.max(0f, (downX - rawX) * direction - touchSlop * 2f);
        float limit = width * (canMove.test(direction) ? 0.65f : 0.10f);
        float resisted = distance / (1f + distance / limit);
        page.setTranslationX(-direction * resisted);
    }

    private void finishSwipe(int step) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            finishMotion();
            move.accept(step);
            return;
        }
        View previous = currentPage.get();
        int width = getWidth();
        if (previous == null || width <= 0) {
            move.accept(step);
            return;
        }

        float offset = previous.getTranslationX();
        int previousHeight = previous.getHeight();
        int previousTop = getTop();
        boolean live = keepOutgoingPage.test(previous);
        Bitmap snapshot = live ? null : capture(previous, width, previousHeight);
        move.accept(step);
        View next = currentPage.get();
        if (next == null) return;

        translatedPage = next;
        if (live) {
            outgoingPage = previous;
            outgoingAccessibility = previous.getImportantForAccessibility();
            outgoingTop = previousTop;
            outgoingLayoutHeight = previous.getLayoutParams().height;
            previous.getLayoutParams().height = previousHeight;
            previous.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS);
            previous.setTranslationX(offset);
            previous.setVisibility(View.VISIBLE);
        } else if (snapshot != null) {
            outgoingSnapshot = new ImageView(getContext());
            outgoingSnapshot.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            outgoingSnapshot.setScaleType(ImageView.ScaleType.FIT_XY);
            outgoingSnapshot.setImageBitmap(snapshot);
            outgoingSnapshot.setTranslationX(offset);
            outgoingSnapshot.addOnLayoutChangeListener((view, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) ->
                    view.setTranslationY(previousTop - getTop()));
            addView(outgoingSnapshot, new LayoutParams(width, previousHeight));
        }
        boolean hasOutgoing = live || snapshot != null;
        float initial = hasOutgoing ? offset + step * width : step * width * 0.18f;
        next.setTranslationX(initial);
        animateToCenter(initial, hasOutgoing ? 290 : 210, hasOutgoing ? step * width : 0f);
    }

    @Override protected void onLayout(boolean changed, int left, int top, int right, int bottom) {
        super.onLayout(changed, left, top, right, bottom);
        if (outgoingPage != null) outgoingPage.setTranslationY(outgoingTop - top);
    }

    private Bitmap capture(View page, int width, int height) {
        if (height <= 0 || page.getWidth() <= 0) return null;
        float scale = Math.min(1f, (float) Math.sqrt(MAX_SNAPSHOT_PIXELS / ((double) width * height)));
        Bitmap snapshot = null;
        try {
            snapshot = Bitmap.createBitmap(Math.max(1, (int) (width * scale)),
                    Math.max(1, (int) (height * scale)), Bitmap.Config.ARGB_8888);
            Canvas canvas = new Canvas(snapshot);
            canvas.scale(scale, scale);
            canvas.translate(-page.getScrollX(), -page.getScrollY());
            page.draw(canvas);
            return snapshot;
        } catch (RuntimeException | OutOfMemoryError e) {
            if (snapshot != null) snapshot.recycle();
            return null;
        }
    }

    private void settleBack() {
        if (settleAnimation != null || translatedPage == null) return;
        float offset = translatedPage.getTranslationX();
        if (offset == 0f || !ValueAnimator.areAnimatorsEnabled()) {
            clearTransition();
        } else {
            animateToCenter(offset, 220, 0f);
        }
    }

    private void animateToCenter(float initial, int duration, float separation) {
        settleAnimation = ValueAnimator.ofFloat(initial, 0f);
        settleAnimation.setDuration(duration);
        settleAnimation.setInterpolator(SETTLE_CURVE);
        settleAnimation.addUpdateListener(animation -> {
            float offset = (float) animation.getAnimatedValue();
            translatedPage.setTranslationX(offset);
            if (outgoingPage != null) outgoingPage.setTranslationX(offset - separation);
            if (outgoingSnapshot != null) outgoingSnapshot.setTranslationX(offset - separation);
        });
        settleAnimation.addListener(new AnimatorListenerAdapter() {
            @Override public void onAnimationEnd(Animator animation) {
                settleAnimation = null;
                clearTransition();
            }
        });
        settleAnimation.start();
    }

    void finishMotion() {
        resetGesture();
        if (settleAnimation != null) {
            settleAnimation.removeAllListeners();
            settleAnimation.cancel();
            settleAnimation = null;
        }
        clearTransition();
    }

    boolean isInMotion() {
        return captured || settleAnimation != null;
    }

    private void clearTransition() {
        if (translatedPage != null) {
            translatedPage.setTranslationX(0f);
            translatedPage = null;
        }
        if (outgoingSnapshot != null) {
            outgoingSnapshot.setImageDrawable(null);
            removeView(outgoingSnapshot);
            outgoingSnapshot = null;
        }
        if (outgoingPage != null) {
            outgoingPage.setVisibility(View.GONE);
            outgoingPage.getLayoutParams().height = outgoingLayoutHeight;
            outgoingPage.setTranslationX(0f);
            outgoingPage.setTranslationY(0f);
            outgoingPage.setImportantForAccessibility(outgoingAccessibility);
            outgoingPage = null;
        }
    }

    private void resetGesture() {
        tracking = false;
        captured = false;
        direction = 0;
    }
}
