package net.torroutes;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import java.util.Random;

/** Artwork and particles behind the connect control. It neither handles nor exposes input. */
final class VeilBackdrop extends View {
    private static final int FRAME_DELAY_MS = 33;
    private static final int FADE_MS = 420;
    private static final int BUBBLE_COUNT = 23;
    private static final float ART_CENTER_Y = 0.43f;

    private final Bitmap logo;
    private final Path ribbon = VeilMark.ribbonPath();
    private final Path details = detailPath();
    private final RectF art;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Bubble[] bubbles = new Bubble[BUBBLE_COUNT];
    private final float density;
    private RadialGradient halo;
    private ValueAnimator fade;
    private float illumination;
    private boolean requested;
    private boolean connected;
    private boolean resumed;
    private long bubblesStarted;

    VeilBackdrop(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        logo = VeilMark.artwork(getResources());
        art = new RectF(0, 0, logo.getWidth(), logo.getHeight());
        density = getResources().getDisplayMetrics().density;
        Random random = new Random(0x5645494CL);
        for (int index = 0; index < bubbles.length; index++) {
            bubbles[index] = new Bubble(random, index, density);
        }
    }

    void setConnectionState(boolean active, boolean ready) {
        if (requested == active && connected == ready) return;
        requested = active;
        if (connected != ready) {
            connected = ready;
            bubblesStarted = ready && mayAnimate() ? SystemClock.uptimeMillis() : 0;
        }
        updateIllumination();
        invalidate();
    }

    void setResumed(boolean foreground) {
        if (resumed == foreground) return;
        resumed = foreground;
        updateVisibility();
    }

    @Override protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (logo != null) updateVisibility();
    }

    @Override protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (logo != null) updateVisibility();
    }

    @Override protected void onDetachedFromWindow() {
        cancelFade();
        bubblesStarted = 0;
        super.onDetachedFromWindow();
    }

    private void updateVisibility() {
        if (connected && mayAnimate()) {
            if (bubblesStarted == 0) bubblesStarted = SystemClock.uptimeMillis();
        } else {
            bubblesStarted = 0;
        }
        updateIllumination();
        invalidate();
    }

    private boolean mayAnimate() {
        return resumed && isShown() && getWindowVisibility() == VISIBLE && ValueAnimator.areAnimatorsEnabled();
    }

    private void updateIllumination() {
        cancelFade();
        float target = requested ? 1f : 0f;
        if (!mayAnimate()) {
            illumination = target;
            return;
        }
        if (illumination == target) return;
        fade = ValueAnimator.ofFloat(illumination, target);
        fade.setDuration(FADE_MS);
        fade.setInterpolator(new DecelerateInterpolator());
        fade.addUpdateListener(animation -> {
            illumination = (float) animation.getAnimatedValue();
            invalidate();
        });
        fade.start();
    }

    private void cancelFade() {
        if (fade == null) return;
        fade.cancel();
        fade = null;
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        if (width > 0 && height > 0) {
            halo = new RadialGradient(width / 2f, height * ART_CENTER_Y, Math.max(width, height) * 0.50f,
                    new int[]{0x9A5228A8, 0x372F2072, 0x00211557}, new float[]{0f, 0.51f, 1f}, Shader.TileMode.CLAMP);
        }
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (halo == null || logo == null) return;
        int width = getWidth();
        int height = getHeight();
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(halo);
        paint.setAlpha(70 + Math.round(175 * illumination));
        canvas.drawRect(0, 0, width, height, paint);
        paint.setShader(null);

        float markWidth = Math.min(width * 0.90f, height * 0.875f);
        float scale = markWidth / VeilMark.WIDTH;
        canvas.save();
        canvas.translate(width * 0.5f - VeilMark.CENTER_X * scale,
                height * ART_CENTER_Y - VeilMark.CENTER_Y * scale);
        canvas.scale(scale, scale);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeJoin(Paint.Join.ROUND);
        paint.setStrokeWidth(4.7f);
        paint.setColor(0xFF9162ED);
        paint.setAlpha(53 + Math.round(33 * illumination));
        canvas.drawPath(ribbon, paint);
        paint.setStrokeWidth(3.5f);
        paint.setAlpha(36);
        canvas.drawPath(details, paint);

        if (illumination > 0) {
            canvas.save();
            canvas.clipPath(ribbon);
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(Math.round(230 * illumination));
            canvas.drawBitmap(logo, null, art, paint);
            canvas.restore();
        }
        canvas.restore();

        if (connected && bubblesStarted != 0 && mayAnimate()) {
            drawBubbles(canvas, width, height, SystemClock.uptimeMillis() - bubblesStarted);
            postInvalidateDelayed(FRAME_DELAY_MS);
        }
    }

    private void drawBubbles(Canvas canvas, int width, int height, long elapsed) {
        paint.setStrokeWidth(0.7f * density);
        for (Bubble bubble : bubbles) {
            if (elapsed < bubble.delay) continue;
            float fraction = (elapsed - bubble.delay) % bubble.duration / (float) bubble.duration;
            float radius = bubble.radius;
            float x = bubble.x * width + bubble.drift * (float) Math.sin(fraction * 5.6f + bubble.phase);
            float y = height + radius - fraction * (height + 2 * radius);
            float visibility = Math.min(1f, Math.min(fraction * 14f, (1f - fraction) * 8f));

            paint.setColor(bubble.color);
            paint.setStyle(Paint.Style.FILL);
            paint.setAlpha(Math.round(37 * visibility));
            canvas.drawCircle(x, y, radius, paint);
            paint.setStyle(Paint.Style.STROKE);
            paint.setAlpha(Math.round(118 * visibility));
            canvas.drawCircle(x, y, radius, paint);
            paint.setStyle(Paint.Style.FILL);
            paint.setColor(0xFFC4ABFF);
            paint.setAlpha(Math.round(92 * visibility));
            canvas.drawCircle(x - radius * 0.30f, y - radius * 0.33f, radius * 0.19f, paint);
        }
    }

    private static Path detailPath() {
        Path path = new Path();
        path.moveTo(264, 74);
        path.cubicTo(334, 75, 370, 105, 407, 180);
        path.lineTo(709, 757);
        path.cubicTo(749, 829, 787, 883, 853, 864);
        path.moveTo(359, 110);
        path.cubicTo(430, 116, 460, 157, 486, 200);
        path.lineTo(685, 572);
        path.moveTo(1204, 74);
        path.cubicTo(1128, 75, 1085, 114, 1037, 175);
        path.lineTo(937, 355);
        path.lineTo(736, 813);
        path.moveTo(1122, 112);
        path.cubicTo(1085, 171, 1069, 234, 1037, 300);
        path.lineTo(762, 820);
        return path;
    }

    private static final class Bubble {
        private static final int[] COLORS = {0xFFB888FF, 0xFF9766FA, 0xFFA77DFF, 0xFF7758F1};
        final long delay;
        final int duration;
        final float x;
        final float radius;
        final float drift;
        final float phase;
        final int color;

        Bubble(Random random, int index, float density) {
            delay = index * 205L;
            duration = 4_500 + random.nextInt(3_900);
            x = 0.035f + random.nextFloat() * 0.93f;
            radius = (4 + random.nextFloat() * 12) * density;
            drift = (5 + random.nextFloat() * 15) * density;
            phase = random.nextFloat() * 6.28f;
            color = COLORS[index % COLORS.length];
        }
    }
}
