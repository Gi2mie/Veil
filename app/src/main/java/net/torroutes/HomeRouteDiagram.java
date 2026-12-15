package net.torroutes;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

final class HomeRouteDiagram extends LinearLayout {
    private static final int NODE_SIZE = 38;
    private static final int ONLINE = 3;
    private static final int[] LABELS = {R.string.home_device, R.string.home_tor, R.string.home_destination};
    private static final int[] GLYPHS = {RouteGlyph.DEVICE, RouteGlyph.SHIELD, RouteGlyph.COUNTRY};

    private final VeilTheme theme;
    private final Track track;
    private final ImageView[] icons = new ImageView[LABELS.length];
    private final GradientDrawable[] activeBadges = new GradientDrawable[LABELS.length];
    private boolean resumed;
    private int stage;
    private float progress;
    private ValueAnimator transition;

    HomeRouteDiagram(Context context, VeilTheme theme, java.util.function.IntConsumer onNode) {
        super(context);
        this.theme = theme;
        setOrientation(VERTICAL);
        setPadding(0, dp(2), 0, dp(2));

        FrameLayout path = new FrameLayout(context);
        track = new Track(context);
        track.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        path.addView(track, new FrameLayout.LayoutParams(-1, dp(NODE_SIZE)));
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.TOP);
        for (int i = 0; i < LABELS.length; i++) {
            LinearLayout node = new LinearLayout(context);
            node.setOrientation(VERTICAL);
            node.setGravity(Gravity.CENTER_HORIZONTAL);
            int index = i;
            node.setContentDescription(context.getString(R.string.node_details, context.getString(LABELS[i])));
            node.setOnClickListener(v -> onNode.accept(index));
            node.setFocusable(true);
            node.setForeground(theme.ripple(context, android.graphics.Color.TRANSPARENT, 18));

            ImageView icon = new ImageView(context);
            icon.setImageDrawable(new RouteGlyph(GLYPHS[i], theme.light ? 0xFF5929BD : 0xFFECD9FF, dp(20)));
            icon.setScaleType(ImageView.ScaleType.CENTER);
            GradientDrawable inactive = badge(theme.light ? 0xFFE7D8F8 : 0xFF2D2145,
                    theme.light ? 0xFFC9AFE9 : 0xFF51406D);
            GradientDrawable active = badge(theme.light ? 0xFFE0CCFA : 0xFF362051,
                    theme.light ? 0xFFBE9CEB : 0xFF6D479C);
            activeBadges[i] = active;
            icon.setBackground(new LayerDrawable(new GradientDrawable[]{inactive, active}));
            icon.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            icons[i] = icon;
            node.addView(icon, new LayoutParams(dp(NODE_SIZE), dp(NODE_SIZE)));

            TextView label = new TextView(context);
            label.setText(LABELS[i]);
            label.setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            label.setTextSize(13);
            label.setTextColor(theme.light ? theme.text : 0xFFE4D3F5);
            label.setGravity(Gravity.CENTER);
            label.setCompoundDrawablesRelative(null, null, new RouteGlyph(RouteGlyph.CHEVRON, theme.accent, dp(13)), null);
            label.setCompoundDrawablePadding(dp(2));
            LayoutParams labelSize = new LayoutParams(-2, -2);
            labelSize.topMargin = dp(8);
            node.addView(label, labelSize);
            row.addView(node, new LayoutParams(0, -2, 1));
        }
        path.addView(row, new FrameLayout.LayoutParams(-1, -2));
        addView(path, new LayoutParams(-1, -2));
        render(0);
    }

    private GradientDrawable badge(int fill, int border) {
        GradientDrawable badge = theme.shape(getContext(), fill, NODE_SIZE / 2);
        badge.setStroke(dp(1), border);
        return badge;
    }

    void setConnectionState(boolean active, boolean tunnelReady, boolean torReady) {
        int next = !active ? 0 : torReady ? ONLINE : tunnelReady ? 2 : 1;
        if (stage == next) return;
        stage = next;
        updateMotion();
    }

    void setResumed(boolean resumed) {
        if (this.resumed == resumed) return;
        this.resumed = resumed;
        updateMotion();
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        if (track != null) updateMotion();
    }

    @Override protected void onDetachedFromWindow() {
        stopTransition();
        render(stage);
        super.onDetachedFromWindow();
    }

    private boolean canAnimateRoute() {
        return resumed && isAttachedToWindow() && isShown() && getWindowVisibility() == VISIBLE
                && ValueAnimator.areAnimatorsEnabled();
    }

    private void updateMotion() {
        stopTransition();
        if (stage == 0 || progress == stage || !canAnimateRoute()) {
            render(stage);
            return;
        }
        transition = ValueAnimator.ofFloat(progress, stage);
        transition.setDuration(Math.max(180, Math.round(320 * Math.abs(stage - progress))));
        transition.setInterpolator(new LinearInterpolator());
        transition.addUpdateListener(animation -> render((float) animation.getAnimatedValue()));
        transition.start();
    }

    private void stopTransition() {
        if (transition == null) return;
        transition.cancel();
        transition = null;
    }

    private void render(float progress) {
        this.progress = progress;
        for (int i = 0; i < icons.length; i++) {
            float amount = clamp(progress - i);
            icons[i].setImageAlpha(214 + Math.round(41 * amount));
            activeBadges[i].setAlpha(Math.round(255 * amount));
        }
        track.invalidate();
    }

    private static float clamp(float value) { return Math.min(1, Math.max(0, value)); }

    private int dp(float value) { return VeilTheme.dp(getContext(), value); }

    private final class Track extends View {
        private static final long PACKET_PERIOD_MS = 1_500;
        private static final int PACKET_COUNT = 3;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Rect visibleBounds = new Rect();
        private final float baselineWidth;
        private final float connectorWidth;
        private final float connectorGlow;
        private final float dashLength;
        private final float packetRadius;
        private final float packetGlow;
        private final float packetTail;
        private final ViewTreeObserver.OnScrollChangedListener scrollVisibility = () -> {
            if (stage == ONLINE && canAnimateRoute() && getLocalVisibleRect(visibleBounds)) invalidate();
        };

        Track(Context context) {
            super(context);
            baselineWidth = dp(1);
            connectorWidth = dp(2);
            connectorGlow = dp(6);
            dashLength = dp(5);
            packetRadius = dp(2);
            packetGlow = dp(5);
            packetTail = dp(10);
        }

        @Override protected void onAttachedToWindow() {
            super.onAttachedToWindow();
            getViewTreeObserver().addOnScrollChangedListener(scrollVisibility);
        }

        @Override protected void onDetachedFromWindow() {
            getViewTreeObserver().removeOnScrollChangedListener(scrollVisibility);
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            float left = getWidth() / 6f;
            float right = getWidth() - left;
            boolean rtl = getLayoutDirection() == LAYOUT_DIRECTION_RTL;
            float start = rtl ? right : left;
            float end = rtl ? left : right;
            float center = getWidth() * .5f;
            float y = getHeight() * .5f;
            drawBaseline(canvas, left, right, y);
            drawConnector(canvas, start, center, y, clamp(progress - 1));
            drawConnector(canvas, center, end, y, clamp(progress - 2));
            if (stage != ONLINE || progress < ONLINE || !canAnimateRoute() || !getLocalVisibleRect(visibleBounds)) return;
            drawPackets(canvas, start, end, y);
            postInvalidateOnAnimation();
        }

        private void drawBaseline(Canvas canvas, float left, float right, float y) {
            paint.setStrokeCap(Paint.Cap.BUTT);
            paint.setStrokeWidth(baselineWidth);
            paint.setColor(theme.light ? 0xAA9661DF : 0xB59F78D2);
            for (float x = left; x < right; x += dashLength * 2) {
                canvas.drawLine(x, y, Math.min(right, x + dashLength), y, paint);
            }
        }

        private void drawConnector(Canvas canvas, float start, float end, float y, float progress) {
            if (progress == 0) return;
            float tip = start + (end - start) * progress;
            paint.setStrokeCap(Paint.Cap.ROUND);
            paint.setStrokeWidth(connectorGlow);
            paint.setColor(theme.light ? 0x229057F5 : 0x3C9C55F7);
            canvas.drawLine(start, y, tip, y, paint);
            paint.setStrokeWidth(connectorWidth);
            paint.setColor(theme.light ? 0xFF8541EE : 0xFFC18CFF);
            canvas.drawLine(start, y, tip, y, paint);
        }

        private void drawPackets(Canvas canvas, float start, float end, float y) {
            float phase = (SystemClock.uptimeMillis() % PACKET_PERIOD_MS) / (float) PACKET_PERIOD_MS;
            float direction = end > start ? 1 : -1;
            for (int i = 0; i < PACKET_COUNT; i++) {
                float distance = (phase + i / (float) PACKET_COUNT) % 1f;
                float x = start + (end - start) * distance;
                paint.setColor(theme.light ? 0xFF7030CC : 0xFFF3DFFF);
                paint.setAlpha(64);
                canvas.drawCircle(x, y, packetGlow, paint);
                paint.setAlpha(158);
                float tail = Math.min(packetTail, Math.abs(x - start)) * direction;
                canvas.drawLine(x - tail, y, x, y, paint);
                paint.setAlpha(255);
                canvas.drawCircle(x, y, packetRadius, paint);
            }
        }
    }
}
