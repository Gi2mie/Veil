package net.torroutes;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.view.Gravity;
import android.view.View;
import android.view.animation.DecelerateInterpolator;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The engine owns the target value. Animation only interpolates confirmed progress. */
final class ConnectProgress extends LinearLayout {
    private static final Pattern BOOTSTRAP = Pattern.compile("^Tor · (.+) · ([0-9]{1,3})%$");
    private final TextView value, label;
    private final Bar bar;
    private final VeilTheme theme;
    private ValueAnimator motion;
    private int target = -1;
    private float displayed;
    private String profile;

    static int percent(String status) {
        if (status.startsWith("Tor подключён · ")) return 100;
        Matcher match = BOOTSTRAP.matcher(status);
        if (!match.matches()) return -1;
        int value = Integer.parseInt(match.group(2));
        return value < 100 ? value : -1;
    }

    ConnectProgress(Context context, VeilTheme theme) {
        super(context);
        this.theme = theme;
        setOrientation(VERTICAL);
        LinearLayout row = new LinearLayout(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        label = VeilSheet.label(context, "", 14, theme.text, false);
        value = VeilSheet.label(context, "", 15, theme.accent, true);
        value.setGravity(Gravity.END);
        value.setMinWidth(dp(54));
        row.addView(label, new LayoutParams(0, -2, 1));
        row.addView(value);
        addView(row, new LayoutParams(-1, -2));
        bar = new Bar(context);
        addView(bar, new LayoutParams(-1, dp(14)));
        setVisibility(GONE);
    }

    private int dp(int v) { return VeilTheme.dp(getContext(), v); }

    void update(String status, boolean enabled, boolean animate) {
        int next = enabled ? percent(status) : -1;
        if (next < 0 || next == 100 && target < 0) {
            if (target >= 0) {
                cancel();
                target = -1;
                profile = null;
                setVisibility(GONE);
            }
            return;
        }
        if (next == 100 && target == 100) return;
        String method = next == 100 ? status.substring(status.indexOf(" · ") + 3)
                : status.substring(6, status.lastIndexOf(" · "));
        if (next == target && method.equals(profile)) {
            if (!animate && motion != null) { cancel(); render(next); }
            return;
        }
        cancel();
        if (target < 0 || next < target || !method.equals(profile)) render(0);
        profile = method;
        target = next;
        setVisibility(VISIBLE);
        label.setText(UiMessages.display(getContext(), method));
        if (!animate || !isShown() || !ValueAnimator.areAnimatorsEnabled() || next == displayed) {
            render(next);
            return;
        }
        motion = ValueAnimator.ofFloat(displayed, next);
        motion.setDuration(Math.min(450, 180 + (long)(next - displayed) * 5));
        motion.setInterpolator(new DecelerateInterpolator());
        motion.addUpdateListener(a -> render((float)a.getAnimatedValue()));
        motion.start();
    }

    private void render(float amount) {
        displayed = amount;
        String rounded = Math.round(amount) + "%";
        if (!rounded.contentEquals(value.getText())) value.setText(rounded);
        bar.invalidate();
    }

    private void cancel() {
        if (motion != null) { motion.cancel(); motion = null; }
    }

    @Override protected void onDetachedFromWindow() {
        cancel();
        if (target >= 0) render(target);
        super.onDetachedFromWindow();
    }

    private final class Bar extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private LinearGradient gradient;

        Bar(Context context) { super(context); }

        @Override protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            gradient = new LinearGradient(0, 0, Math.max(w, 1), 0,
                    theme.light ? 0xFF7132DE : 0xFFB890F9, theme.positive, Shader.TileMode.CLAMP);
        }

        @Override protected void onDraw(Canvas canvas) {
            float middle = getHeight() * .5f;
            float radius = dp(3);
            float end = getWidth() * displayed / 100f;
            paint.setShader(null);
            paint.setColor(theme.light ? 0x337132DE : 0x44DEC9FF);
            canvas.drawRoundRect(0, middle-radius, getWidth(), middle+radius, radius, radius, paint);
            if (end > 0) {
                paint.setColor(theme.accent);
                paint.setShader(gradient);
                canvas.drawRoundRect(0, middle-radius, end, middle+radius, radius, radius, paint);
            }
        }
    }
}
