package net.torroutes;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.Gravity;
import android.view.View;
import android.view.animation.LinearInterpolator;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

final class ConnectionCheck {
    enum Stage {
        VPN(RouteGlyph.SHIELD),
        TOR(RouteGlyph.ROUTES),
        REQUEST(RouteGlyph.LINK);

        final int symbol;

        Stage(int symbol) { this.symbol = symbol; }

        CharSequence label(Context context) {
            switch (this) {
                case VPN: return "VPN";
                case TOR: return "Tor";
                default: return context.getText(R.string.sheet_test_request);
            }
        }
    }

    static final class Result {
        final String vpn;
        final String tor;
        final String request;

        Result(String vpn, String tor, String request) {
            this.vpn = vpn;
            this.tor = tor;
            this.request = request;
        }

        boolean vpnReady() { return "включён".equals(vpn); }

        boolean torReady() { return "цепочка готова".equals(tor) || "Orbot подключён".equals(tor); }

        boolean verified() { return "Tor Project подтвердил выход".equals(request); }
    }

    private ConnectionCheck() {}

    static void show(Activity activity) {
        new DiagnosticSheet(activity).show();
    }

    private static final class DiagnosticSheet {
        private static final long STAGE_INTERVAL_MS = 280;
        private final Activity activity;
        private final VeilTheme theme;
        private final VeilSheet dialog;
        private final LinearLayout banner;
        private final ImageView summaryIcon;
        private final TextView summary;
        private final TextView advice;
        private final StepRow[] steps;
        private final Timeline timeline;
        private final Handler handler = new Handler(Looper.getMainLooper());
        private final Runnable advance = this::advance;
        private int reached = -1;
        private int displayed = -1;
        private long nextStageAt;
        private Result result;
        private boolean finished;

        DiagnosticSheet(Activity activity) {
            this.activity = activity;
            theme = VeilTheme.read(activity);
            dialog = new VeilSheet(activity, theme, R.string.check_title, true);
            LinearLayout body = dialog.body();
            banner = new LinearLayout(activity);
            banner.setGravity(Gravity.CENTER_VERTICAL);
            banner.setMinimumHeight(dp(activity, 47));
            banner.setPaddingRelative(dp(activity, 13), dp(activity, 9), dp(activity, 13), dp(activity, 9));
            banner.setBackground(theme.shape(activity, theme.tint, 13));
            body.addView(banner, new LinearLayout.LayoutParams(-1, -2));
            summaryIcon = icon(activity, RouteGlyph.PULSE, theme.accent, 20);
            banner.addView(summaryIcon, new LinearLayout.LayoutParams(dp(activity, 20), dp(activity, 20)));
            summary = VeilSheet.label(activity, activity.getText(R.string.check_wait), 15, theme.accent, true);
            summary.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            LinearLayout.LayoutParams status = new LinearLayout.LayoutParams(0, -2, 1);
            status.setMarginStart(dp(activity, 11));
            banner.addView(summary, status);

            FrameLayout group = new FrameLayout(activity);
            group.setBackground(theme.surface(activity, theme.card, 17));
            LinearLayout.LayoutParams groupSize = new LinearLayout.LayoutParams(-1, -2);
            groupSize.topMargin = dp(activity, 13);
            body.addView(group, groupSize);

            LinearLayout rows = new LinearLayout(activity);
            rows.setOrientation(LinearLayout.VERTICAL);
            rows.setPaddingRelative(dp(activity, 13), dp(activity, 3), dp(activity, 13), dp(activity, 3));
            Stage[] stages = Stage.values();
            steps = new StepRow[stages.length];
            for (int index = 0; index < stages.length; index++) {
                StepRow row = new StepRow(activity, theme, stages[index]);
                steps[index] = row;
                rows.addView(row, new LinearLayout.LayoutParams(-1, -2));
            }
            timeline = new Timeline(activity, theme, rows, steps);
            group.addView(timeline, new FrameLayout.LayoutParams(-1, -1));
            group.addView(rows, new FrameLayout.LayoutParams(-1, -2));
            advice = VeilSheet.label(activity, "", 14, theme.muted, false);
            advice.setVisibility(View.GONE);
            advice.setPadding(0, dp(activity, 12), 0, 0);
            body.addView(advice, new LinearLayout.LayoutParams(-1, -2));
        }

        void show() {
            dialog.addAction(R.string.close, true, dialog::dismiss);
            dialog.setOnDismissListener(ignored -> {
                handler.removeCallbacksAndMessages(null);
                timeline.stop();
            });
            dialog.show();
            RouteVpn.checkConnection(stage -> handler.post(() -> {
                if (finished || stage.ordinal() <= reached) return;
                reached = stage.ordinal();
                advance();
            })).whenComplete((checked, failure) -> handler.post(() -> {
                result = failure == null ? checked : null;
                finished = true;
                advance();
            }));
        }

        private void advance() {
            handler.removeCallbacks(advance);
            if (!dialog.isShowing() || activity.isFinishing() || activity.isDestroyed()) return;
            boolean animate = ValueAnimator.areAnimatorsEnabled();
            long now = SystemClock.uptimeMillis();
            if (animate && now < nextStageAt) {
                handler.postAtTime(advance, nextStageAt);
                return;
            }
            if (displayed < reached) {
                displayed = animate ? displayed + 1 : reached;
                for (int index = 0; index < steps.length; index++) {
                    steps[index].progress(index == displayed, index < displayed);
                }
                timeline.moveTo(displayed, animate);
                if (animate) {
                    nextStageAt = now + STAGE_INTERVAL_MS;
                    if (displayed < reached || finished) handler.postAtTime(advance, nextStageAt);
                    return;
                }
            }
            if (finished) showResults();
        }

        private void showResults() {
            boolean verified = result != null && result.verified();
            if (!verified && advice.getVisibility() != View.VISIBLE) {
                int hint = R.string.hint_other;
                if (result != null) {
                    if (!result.vpnReady()) hint = R.string.hint_vpn;
                    else if ("ожидает сеть".equals(result.tor) || "восстанавливается после смены сети".equals(result.tor))
                        hint = R.string.hint_network;
                    else if (result.tor.contains("Orbot") && !result.torReady()) hint = R.string.hint_orbot;
                    else if (!result.torReady()) hint = R.string.hint_tor;
                    else if ("истекло время ожидания".equals(result.request)) hint = R.string.hint_timeout;
                }
                advice.setText(hint);
                advice.setVisibility(View.VISIBLE);
                dialog.addAction(R.string.test_again, false, () -> {
                    dialog.dismiss();
                    ConnectionCheck.show(activity);
                });
            }
            int color = verified ? theme.positive : theme.accent;
            timeline.finish(verified);
            banner.setBackground(theme.shape(activity, verified ? theme.positiveFill : theme.tint, 13));
            setSymbol(summaryIcon, verified ? RouteGlyph.SHIELD_CHECK : RouteGlyph.PULSE, color, 20);
            summary.setTextColor(color);
            if (verified) summary.setText(R.string.sheet_check_passed);
            else if (result == null) summary.setText(R.string.check_interrupted);
            else summary.setText(reached == Stage.REQUEST.ordinal()
                    ? R.string.check_exit_unverified : R.string.sheet_check_incomplete);
            if (result != null) {
                steps[Stage.VPN.ordinal()].result(UiMessages.display(activity, result.vpn), result.vpnReady());
                steps[Stage.TOR.ordinal()].result(UiMessages.display(activity, result.tor), result.torReady());
                steps[Stage.REQUEST.ordinal()].result(UiMessages.display(activity, result.request), verified);
            } else {
                for (int index = 0; index < steps.length; index++) {
                    steps[index].result(activity.getText(index <= reached ? R.string.check_interrupted
                            : R.string.check_skipped), false);
                }
            }
        }
    }

    private static final class StepRow extends LinearLayout {
        private final VeilTheme theme;
        private final Stage stage;
        private final FrameLayout badge;
        private final ImageView glyph;
        private final TextView title;
        private final TextView detail;

        StepRow(Context context, VeilTheme theme, Stage stage) {
            super(context);
            this.theme = theme;
            this.stage = stage;
            setMinimumHeight(dp(context, 60));
            setPadding(0, dp(context, 8), 0, dp(context, 8));
            setGravity(Gravity.CENTER_VERTICAL);
            badge = new FrameLayout(context);
            badge.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            glyph = icon(context, stage.symbol, theme.muted, 17);
            badge.addView(glyph, new FrameLayout.LayoutParams(dp(context, 17), dp(context, 17), Gravity.CENTER));
            addView(badge, new LinearLayout.LayoutParams(dp(context, 30), dp(context, 30)));

            LinearLayout labels = new LinearLayout(context);
            labels.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams column = new LinearLayout.LayoutParams(0, -2, 1);
            column.setMarginStart(dp(context, 12));
            addView(labels, column);
            title = VeilSheet.label(context, stage.label(context), 15, theme.text, true);
            detail = VeilSheet.label(context, "", 13, theme.muted, false);
            labels.addView(title);
            labels.addView(detail);
            progress(false, false);
        }

        void progress(boolean current, boolean visited) {
            Context context = getContext();
            boolean reached = current || visited;
            badge.setBackground(theme.shape(context, reached ? theme.tint : theme.input, 99));
            setSymbol(glyph, stage.symbol, reached ? theme.accent : theme.muted, 17);
            title.setTextColor(current ? theme.accent : reached ? theme.text : theme.muted);
            detail.setText(visited ? "" : context.getText(current ? R.string.check_running : R.string.sheet_step_queued));
            detail.setVisibility(visited ? INVISIBLE : VISIBLE);
        }

        void result(CharSequence value, boolean ready) {
            badge.setBackground(theme.shape(getContext(), ready ? theme.positiveFill : theme.tint, 99));
            setSymbol(glyph, ready ? RouteGlyph.CHECK : stage.symbol, ready ? theme.positive : theme.muted, 17);
            title.setTextColor(theme.text);
            detail.setVisibility(VISIBLE);
            detail.setText(value);
        }
    }

    private static final class Timeline extends View {
        private final VeilTheme theme;
        private final LinearLayout rows;
        private final StepRow[] steps;
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private ValueAnimator travel;
        private ValueAnimator pulse;
        private int stage = -1;
        private float position;
        private float phase;
        private boolean success;

        Timeline(Context context, VeilTheme theme, LinearLayout rows, StepRow[] steps) {
            super(context);
            this.theme = theme;
            this.rows = rows;
            this.steps = steps;
            setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
            paint.setStrokeCap(Paint.Cap.ROUND);
        }

        void moveTo(int stage, boolean animate) {
            this.stage = stage;
            if (travel != null) travel.cancel();
            if (!animate) {
                stop();
                position = stage;
                invalidate();
                return;
            }
            if (position != stage) {
                travel = ValueAnimator.ofFloat(position, stage);
                travel.setDuration(240);
                travel.addUpdateListener(animation -> {
                    position = (float) animation.getAnimatedValue();
                    invalidate();
                });
                travel.start();
            }
            if (pulse == null) {
                pulse = ValueAnimator.ofFloat(0f, 1f);
                pulse.setInterpolator(new LinearInterpolator());
                pulse.setDuration(1_300);
                pulse.setRepeatCount(ValueAnimator.INFINITE);
                pulse.addUpdateListener(animation -> {
                    phase = (float) animation.getAnimatedValue();
                    invalidate();
                });
                pulse.start();
            }
            invalidate();
        }

        void finish(boolean verified) {
            stop();
            success = verified;
            position = Math.max(0, stage);
            invalidate();
        }

        void stop() {
            if (travel != null) {
                travel.cancel();
                travel = null;
            }
            if (pulse != null) {
                pulse.cancel();
                pulse = null;
            }
        }

        @Override protected void onDetachedFromWindow() {
            stop();
            super.onDetachedFromWindow();
        }

        @Override protected void onDraw(Canvas canvas) {
            super.onDraw(canvas);
            if (rows.getHeight() == 0) return;
            float x = rows.getLeft() + steps[0].getLeft() + steps[0].badge.getLeft() + steps[0].badge.getWidth() / 2f;
            float start = center(0);
            float end = center(steps.length - 1);
            paint.setColor(theme.border);
            paint.setStrokeWidth(dp(getContext(), 2));
            canvas.drawLine(x, start, x, end, paint);
            if (position > 0f) {
                int base = Math.min((int) position, steps.length - 2);
                float y = center(base) + (center(base + 1) - center(base)) * (position - base);
                paint.setColor(success ? theme.positive : theme.accent);
                canvas.drawLine(x, start, x, y, paint);
            }
            if (pulse != null && stage >= 0) {
                paint.setColor(theme.accent);
                paint.setAlpha(Math.round(150 * (1f - phase)));
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(dp(getContext(), 1));
                float size = dp(getContext(), 16) + dp(getContext(), 6) * phase;
                canvas.drawCircle(x, center(stage), size, paint);
                paint.setStyle(Paint.Style.FILL);
            }
        }

        private float center(int index) {
            StepRow row = steps[index];
            return rows.getTop() + row.getTop() + row.badge.getTop() + row.badge.getHeight() / 2f;
        }
    }

    private static ImageView icon(Context context, int symbol, int color, int size) {
        ImageView icon = new ImageView(context);
        setSymbol(icon, symbol, color, size);
        icon.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return icon;
    }

    private static void setSymbol(ImageView icon, int symbol, int color, int size) {
        icon.setImageDrawable(new RouteGlyph(symbol, color, dp(icon.getContext(), size)));
    }

    private static int dp(Context context, float value) { return VeilTheme.dp(context, value); }
}
