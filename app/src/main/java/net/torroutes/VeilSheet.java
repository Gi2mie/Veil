package net.torroutes;

import android.animation.ValueAnimator;
import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.Window;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

final class VeilSheet extends Dialog {
    private final Activity owner;
    private final VeilTheme theme;
    private final LinearLayout body;
    private final LinearLayout actions;
    private final View separator;
    private int keyboardLimit = Integer.MAX_VALUE;

    VeilSheet(Activity owner, VeilTheme theme, int title, boolean scrollBody) {
        super(owner);
        this.owner = owner;
        this.theme = theme;
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        setTitle(title);
        setCanceledOnTouchOutside(true);

        LinearLayout panel = new LinearLayout(owner) {
            @Override protected void onMeasure(int widthSpec, int heightSpec) {
                int screenHeight = dp(owner, getResources().getConfiguration().screenHeightDp * 0.87f);
                screenHeight = Math.min(screenHeight, keyboardLimit);
                int height = View.MeasureSpec.getMode(heightSpec) == View.MeasureSpec.UNSPECIFIED
                        ? screenHeight : Math.min(screenHeight, View.MeasureSpec.getSize(heightSpec));
                int mode = scrollBody ? View.MeasureSpec.AT_MOST : View.MeasureSpec.EXACTLY;
                super.onMeasure(widthSpec, View.MeasureSpec.makeMeasureSpec(height, mode));
            }
        };
        panel.setOrientation(LinearLayout.VERTICAL);
        int edge = dp(owner, 20);
        panel.setPaddingRelative(edge, 0, edge, dp(owner, 12));
        GradientDrawable surface = new GradientDrawable();
        surface.setColor(theme.sheet);
        float radius = dp(owner, 28);
        surface.setCornerRadii(new float[] {radius, radius, radius, radius, 0, 0, 0, 0});
        surface.setStroke(dp(owner, 1), theme.border);
        panel.setBackground(surface);

        addHandle(panel);

        TextView heading = label(owner, owner.getText(title), 27, theme.text, true);
        heading.setAccessibilityHeading(true);
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(-1, -2);
        titleParams.bottomMargin = dp(owner, 14);
        panel.addView(heading, titleParams);

        body = new LinearLayout(owner);
        body.setOrientation(LinearLayout.VERTICAL);
        if (scrollBody) {
            ScrollView viewport = new ScrollView(owner);
            viewport.setClipToPadding(false);
            viewport.setHorizontalScrollBarEnabled(false);
            viewport.addView(body, new ScrollView.LayoutParams(-1, -2));
            panel.addView(viewport, new LinearLayout.LayoutParams(-1, -2, 1));
        } else {
            panel.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));
        }

        separator = new View(owner);
        separator.setBackgroundColor(theme.border);
        LinearLayout.LayoutParams separatorParams = new LinearLayout.LayoutParams(-1, dp(owner, 1));
        separatorParams.topMargin = dp(owner, 12);
        panel.addView(separator, separatorParams);
        separator.setVisibility(View.GONE);
        actions = new LinearLayout(owner);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams actionsParams = new LinearLayout.LayoutParams(-1, -2);
        actionsParams.topMargin = dp(owner, 12);
        panel.addView(actions, actionsParams);
        actions.setVisibility(View.GONE);

        setContentView(panel);
        // Floating windows can pan a tall sheet up to the status bar and still leave its
        // actions behind the IME. Constrain the body, keeping the footer in the visible frame.
        android.graphics.Rect visible = new android.graphics.Rect();
        panel.getViewTreeObserver().addOnGlobalLayoutListener(() -> {
            panel.getWindowVisibleDisplayFrame(visible);
            int cap = visible.height() > 0 ? visible.height() : Integer.MAX_VALUE;
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsets insets = panel.getRootWindowInsets();
                if (insets != null && insets.isVisible(android.view.WindowInsets.Type.ime())) {
                    android.graphics.Insets reserved = insets.getInsets(android.view.WindowInsets.Type.ime()
                            | android.view.WindowInsets.Type.systemBars());
                    int window = owner.getWindowManager().getCurrentWindowMetrics().getBounds().height();
                    int space = window - reserved.top - reserved.bottom;
                    if (space > 0) cap = Math.min(cap, space);
                }
            }
            if (cap != keyboardLimit) {
                keyboardLimit = cap;
                panel.requestLayout();
            }
        });
    }

    private void addHandle(LinearLayout panel) {
        FrameLayout handle = new FrameLayout(owner);
        handle.setContentDescription(owner.getText(R.string.close));
        handle.setOnClickListener(view -> cancel());
        View grip = new View(owner);
        grip.setBackground(theme.shape(owner, theme.accent, 3));
        grip.setAlpha(.55f);
        grip.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        FrameLayout.LayoutParams mark = new FrameLayout.LayoutParams(dp(owner, 40), dp(owner, 4),
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        mark.topMargin = dp(owner, 9);
        handle.addView(grip, mark);
        LinearLayout.LayoutParams target = new LinearLayout.LayoutParams(dp(owner, 104), dp(owner, 23));
        target.gravity = Gravity.CENTER_HORIZONTAL;
        panel.addView(handle, target);

        int slop = ViewConfiguration.get(owner).getScaledTouchSlop();
        int dismissDistance = dp(owner, 48);
        handle.setOnTouchListener(new View.OnTouchListener() {
            private float downX;
            private float downY;
            private boolean tracking;
            private boolean dragging;

            @Override public boolean onTouch(View view, MotionEvent event) {
                float dx = event.getRawX() - downX;
                float dy = event.getRawY() - downY;
                switch (event.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        panel.animate().cancel();
                        panel.setTranslationY(0);
                        downX = event.getRawX();
                        downY = event.getRawY();
                        tracking = true;
                        dragging = false;
                        break;
                    case MotionEvent.ACTION_MOVE:
                        if (!tracking) break;
                        if (!dragging && (Math.abs(dx) > slop || Math.abs(dy) > slop)) {
                            dragging = dy > Math.abs(dx);
                            tracking = dragging;
                        }
                        if (dragging) panel.setTranslationY(Math.max(0f, dy - slop));
                        break;
                    case MotionEvent.ACTION_UP:
                        if (dragging && dy >= dismissDistance) cancel();
                        else if (tracking && !dragging && Math.abs(dx) <= slop && Math.abs(dy) <= slop) view.performClick();
                        else settle();
                        break;
                    case MotionEvent.ACTION_POINTER_DOWN:
                    case MotionEvent.ACTION_CANCEL:
                        settle();
                        break;
                }
                return true;
            }

            private void settle() {
                dragging = false;
                tracking = false;
                if (panel.getTranslationY() == 0f) return;
                if (ValueAnimator.areAnimatorsEnabled()) panel.animate().translationY(0).setDuration(160).start();
                else panel.setTranslationY(0);
            }
        });
    }

    LinearLayout body() { return body; }

    Button addAction(int label, boolean primary, Runnable action) {
        Button button = new Button(owner);
        button.setAllCaps(false);
        button.setLetterSpacing(0);
        button.setText(label);
        button.setTextSize(14);
        button.setTextColor(new ColorStateList(
                new int[][] {new int[] {-android.R.attr.state_enabled}, new int[0]},
                new int[] {theme.muted, primary ? theme.onPrimary : theme.accent}));
        button.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        button.setGravity(Gravity.CENTER);
        button.setMinimumHeight(dp(owner, 50));
        button.setPaddingRelative(dp(owner, 8), dp(owner, 6), dp(owner, 8), dp(owner, 6));
        button.setStateListAnimator(null);
        button.setBackgroundTintList(null);
        button.setBackground(theme.ripple(owner, primary ? theme.primary : theme.tint, 14));
        if (action != null) button.setOnClickListener(view -> action.run());

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -1, 1);
        if (actions.getChildCount() > 0) params.setMarginStart(dp(owner, 10));
        actions.addView(button, params);
        actions.setVisibility(View.VISIBLE);
        separator.setVisibility(View.VISIBLE);
        return button;
    }

    @Override protected void onStart() {
        super.onStart();
        Window window = getWindow();
        if (window == null) return;
        window.setGravity(Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
        window.setDimAmount(theme.light ? 0.43f : 0.56f);
        int width = owner.getResources().getConfiguration().screenWidthDp;
        window.setLayout(width > 600 ? dp(owner, 560) : -1, -2);
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        window.setNavigationBarColor(theme.sheet);
        window.setNavigationBarContrastEnforced(false);
        View decor = window.getDecorView();
        int flags = decor.getSystemUiVisibility();
        int navigation = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
        decor.setSystemUiVisibility(theme.light ? flags | navigation : flags & ~navigation);
    }

    static TextView label(Context context, CharSequence title, float size, int color, boolean bold) {
        TextView label = new TextView(context);
        label.setText(title);
        label.setTextSize(size);
        label.setTextColor(color);
        if (bold) label.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        return label;
    }

    private static int dp(Context context, float value) { return VeilTheme.dp(context, value); }
}
