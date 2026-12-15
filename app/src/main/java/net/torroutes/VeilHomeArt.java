package net.torroutes;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PathMeasure;
import android.graphics.RadialGradient;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.animation.DecelerateInterpolator;

/** Animated ribbon texture behind the entire Home screen. */
final class VeilHomeArt extends HomeArtworkView {
    private static final int MESH_STEPS = 24;
    private static final int MESH_STRIDE = 2 * (MESH_STEPS + 1);
    private static final float CYCLE = (float) (2 * Math.PI);

    private final boolean light;
    private final Bitmap texture;
    private final RectF textureBounds = new RectF();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final float[] mesh = new float[MESH_STRIDE * (MESH_STEPS + 1)];
    private final float[] upperWave = new float[MESH_STEPS + 1];
    private final float[] lowerWave = new float[MESH_STEPS + 1];
    private Shader bottomScrim;
    private Shader centerScrim;
    private float ribbonPhase = .15f;

    VeilHomeArt(Context context, boolean light) {
        super(context);
        this.light = light;
        texture = BitmapFactory.decodeResource(getResources(),
                light ? R.drawable.veil_home_light : R.drawable.veil_home_twilight);
    }

    @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
        super.onSizeChanged(width, height, oldWidth, oldHeight);
        if (width <= 0 || height <= 0) return;
        textureBounds.set(-width * .08f, -height * .07f, width * 1.08f, height * 1.06f);
        bottomScrim = new LinearGradient(0, height * .48f, 0, height,
                light ? new int[]{0x00F1E7FE, 0x42F1E7FE, 0xFFF1E7FE}
                        : new int[]{0x00171029, 0x40171029, 0xFF171029},
                new float[]{0f, .53f, 1f}, Shader.TileMode.CLAMP);
        centerScrim = new RadialGradient(width * .48f, height * .39f,
                Math.max(width * .56f, height * .32f),
                light ? new int[]{0x8EECE0FA, 0x40ECE0FA, 0x00ECE0FA}
                        : new int[]{0xC31D1331, 0x6B1D1331, 0x001D1331},
                new float[]{0f, .56f, 1f}, Shader.TileMode.CLAMP);
    }

    @Override boolean continuouslyMoves() { return true; }

    @Override void drawFrame(Canvas canvas, long elapsed, boolean animate) {
        if (bottomScrim == null) return;
        paint.setAlpha(255);
        int saved = canvas.save();
        if (!light) canvas.scale(-1f, 1f, getWidth() / 2f, 0f);
        if (animate) {
            ribbonPhase = (ribbonPhase + elapsed / (13_500f - 5_400f * connectionLevel)) % 1f;
            drawRibbons(canvas);
        } else {
            canvas.drawBitmap(texture, null, textureBounds, paint);
        }
        canvas.restoreToCount(saved);

        paint.setColor(light ? 0xFFF2E8FC : 0xFF181128);
        paint.setAlpha(Math.round((light ? 95 : 178) - 23f * connectionLevel));
        canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
        paint.setAlpha(255);
        paint.setShader(centerScrim);
        canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
        paint.setShader(bottomScrim);
        canvas.drawRect(0, 0, getWidth(), getHeight(), paint);
        paint.setShader(null);
    }

    private void drawRibbons(Canvas canvas) {
        float phase = ribbonPhase * CYCLE;
        float textureWidth = textureBounds.width();
        float textureHeight = textureBounds.height();
        float amplitude = .50f + .50f * connectionLevel;
        for (int column = 0; column <= MESH_STEPS; column++) {
            float u = column / (float) MESH_STEPS;
            upperWave[column] = (float) Math.sin(phase - 5.8f * u);
            lowerWave[column] = (float) Math.sin(phase + 5.2f * u + 1.9f);
        }
        for (int row = 0; row <= MESH_STEPS; row++) {
            float v = row / (float) MESH_STEPS;
            float sideWave = (float) Math.sin(phase + 6.1f * v);
            float diagonalWave = (float) Math.sin(2f * phase - 4.2f * v + 1.3f);
            float horizontalReach = textureWidth * .071f * amplitude;
            float verticalReach = textureHeight * .063f * amplitude * edgeBlend(v);
            for (int column = 0; column <= MESH_STEPS; column++) {
                float u = column / (float) MESH_STEPS;
                float sweep = mix(sideWave, diagonalWave, u * .8f);
                float rise = mix(upperWave[column], lowerWave[column], v);
                int vertex = row * MESH_STRIDE + 2 * column;
                mesh[vertex] = textureBounds.left + u * textureWidth + horizontalReach * edgeBlend(u) * sweep;
                mesh[vertex + 1] = textureBounds.top + v * textureHeight + verticalReach * rise;
            }
        }
        canvas.drawBitmapMesh(texture, MESH_STEPS, MESH_STEPS, mesh, 0, null, 0, paint);
    }

    private static float edgeBlend(float position) {
        return Math.min(1f, 7f * Math.min(position, 1f - position));
    }

    private static float mix(float start, float end, float fraction) {
        return start + (end - start) * fraction;
    }

    /** The Veil mark and its perspective orbit, drawn separately from the screen background. */
    static final class Logo extends HomeArtworkView {
        private static final int PARTICLES = 3;
        private static final float CONNECTING_ORBIT_MS = 8_600f;
        private static final float ONLINE_ORBIT_MS = 3_400f;

        private final boolean light;
        private final VeilMark mark;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path backArc = new Path();
        private final Path frontArc = new Path();
        private final PathMeasure orbit = new PathMeasure();
        private final float[] particlePosition = new float[2];
        private Shader glow;
        private float glowRadius;
        private float orbitLength;
        private float orbitPhase = .11f;

        Logo(Context context, boolean light) {
            super(context);
            this.light = light;
            mark = new VeilMark(context, light);
        }

        @Override protected void onSizeChanged(int width, int height, int oldWidth, int oldHeight) {
            super.onSizeChanged(width, height, oldWidth, oldHeight);
            if (width <= 0 || height <= 0) return;
            float centerX = width * .5f;
            float centerY = height * .51f;
            float markWidth = Math.min(width * .87f, height * .83f * VeilMark.WIDTH / VeilMark.HEIGHT);
            float markHeight = markWidth * VeilMark.HEIGHT / VeilMark.WIDTH;
            mark.setBounds(Math.round(centerX - markWidth / 2f), Math.round(centerY - markHeight / 2f),
                    Math.round(centerX + markWidth / 2f), Math.round(centerY + markHeight / 2f));

            Path track = new Path();
            track.addOval(width * .045f, height * .20f, width * .955f, height * .79f, Path.Direction.CW);
            Matrix tilt = new Matrix();
            tilt.setRotate(-23, centerX, height * .495f);
            track.transform(tilt);
            orbit.setPath(track, true);
            orbitLength = orbit.getLength();
            frontArc.reset();
            backArc.reset();
            orbit.getSegment(0, orbitLength * .5f, frontArc, true);
            orbit.getSegment(orbitLength * .5f, orbitLength, backArc, true);
            glowRadius = Math.min(width, height) * .060f;
            glow = new RadialGradient(0, 0, glowRadius,
                    light ? new int[]{0xFFB55EFF, 0x717934EC, 0x007934EC}
                            : new int[]{0xFFDEC1FF, 0x807F39F6, 0x007F39F6},
                    new float[]{0f, .26f, 1f}, Shader.TileMode.CLAMP);
        }

        @Override boolean continuouslyMoves() { return connectionLevel > 0f; }

        @Override void drawFrame(Canvas canvas, long elapsed, boolean animate) {
            if (glow == null) return;
            if (connectionLevel > 0f) {
                float online = Math.max(0f, (connectionLevel - CONNECTING_LEVEL) / (1f - CONNECTING_LEVEL));
                float orbitDuration = mix(CONNECTING_ORBIT_MS, ONLINE_ORBIT_MS, online);
                orbitPhase = (orbitPhase + elapsed / orbitDuration) % 1f;
                drawOrbitHalf(canvas, false);
            }
            int idleAlpha = light ? 187 : 167;
            mark.setAlpha(idleAlpha + Math.round((255 - idleAlpha) * connectionLevel));
            mark.draw(canvas);
            if (connectionLevel > 0f) drawOrbitHalf(canvas, true);
        }

        private void drawOrbitHalf(Canvas canvas, boolean front) {
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(Math.max(1f, getWidth() * .0025f));
            paint.setColor(light ? 0xFFA656F6 : 0xFF9850F5);
            paint.setAlpha(Math.round((front ? 147 : 82) * connectionLevel));
            canvas.drawPath(front ? frontArc : backArc, paint);
            paint.setStyle(Paint.Style.FILL);
            for (int i = 0; i < PARTICLES; i++) {
                float phase = (orbitPhase + i / (float) PARTICLES) % 1f;
                if ((phase < .5f) == front) drawParticle(canvas, phase, front);
            }
        }

        private void drawParticle(Canvas canvas, float phase, boolean front) {
            if (!orbit.getPosTan(phase * orbitLength, particlePosition, null)) return;
            float depth = front ? 1f : .82f;
            float pulse = .90f + .10f * (float) Math.sin(phase * CYCLE);
            int saved = canvas.save();
            canvas.translate(particlePosition[0], particlePosition[1]);
            canvas.scale(depth * pulse, depth * pulse);
            paint.setShader(glow);
            paint.setAlpha(Math.round(255 * connectionLevel));
            canvas.drawCircle(0, 0, glowRadius, paint);
            paint.setShader(null);
            paint.setColor(0xFFFFF3FF);
            paint.setAlpha(Math.round(255 * connectionLevel));
            canvas.drawCircle(0, 0, glowRadius * .17f, paint);
            canvas.restoreToCount(saved);
        }
    }
}

/** Drives frame updates on Home only while its artwork is visible and system animation is enabled. */
abstract class HomeArtworkView extends View {
    static final float CONNECTING_LEVEL = .60f;

    private final Rect visibleBounds = new Rect();
    private final ViewTreeObserver.OnScrollChangedListener scrollVisibility = this::onParentScroll;
    private ValueAnimator fade;
    private boolean resumed;
    private long lastFrame;
    private float targetLevel;
    float connectionLevel;

    HomeArtworkView(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    final void setConnectionState(boolean active, boolean ready) {
        float level = ready ? 1f : active ? CONNECTING_LEVEL : 0f;
        if (targetLevel == level) return;
        targetLevel = level;
        updateLevel();
    }

    final void setResumed(boolean resumed) {
        if (this.resumed == resumed) return;
        this.resumed = resumed;
        lastFrame = 0;
        updateLevel();
    }

    private void updateLevel() {
        cancelFade();
        if (!canAnimate() || connectionLevel == targetLevel) {
            connectionLevel = targetLevel;
            invalidate();
            return;
        }
        fade = ValueAnimator.ofFloat(connectionLevel, targetLevel);
        fade.setDuration(340);
        fade.setInterpolator(new DecelerateInterpolator());
        fade.addUpdateListener(animation -> {
            connectionLevel = (float) animation.getAnimatedValue();
            invalidate();
        });
        fade.start();
    }

    private boolean canAnimate() {
        return resumed && isShown() && getWindowVisibility() == VISIBLE
                && ValueAnimator.areAnimatorsEnabled() && getLocalVisibleRect(visibleBounds);
    }

    private void onParentScroll() {
        if (!getLocalVisibleRect(visibleBounds)) {
            lastFrame = 0;
            cancelFade();
            connectionLevel = targetLevel;
        } else if (lastFrame == 0 && continuouslyMoves()) {
            invalidate();
        }
    }

    private void cancelFade() {
        if (fade == null) return;
        fade.cancel();
        fade = null;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnScrollChangedListener(scrollVisibility);
    }

    @Override public void onVisibilityAggregated(boolean visible) {
        super.onVisibilityAggregated(visible);
        lastFrame = 0;
        updateLevel();
    }

    @Override protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnScrollChangedListener(scrollVisibility);
        lastFrame = 0;
        cancelFade();
        super.onDetachedFromWindow();
    }

    @Override protected final void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        boolean animate = continuouslyMoves() && canAnimate();
        long elapsed = 0;
        if (animate) {
            long now = SystemClock.uptimeMillis();
            if (lastFrame != 0) elapsed = Math.min(64, now - lastFrame);
            lastFrame = now;
            postInvalidateOnAnimation();
        } else {
            lastFrame = 0;
        }
        drawFrame(canvas, elapsed, animate);
    }

    abstract boolean continuouslyMoves();
    abstract void drawFrame(Canvas canvas, long elapsed, boolean animate);
}
