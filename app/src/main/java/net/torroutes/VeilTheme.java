package net.torroutes;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;

final class VeilTheme {
    private static final String PREFERENCES = "interface";
    private static final String LIGHT = "light_theme";
    private static final String MODE = "theme_mode";
    static final int SYSTEM = 0, VEIL = 1, DUSK = 2;

    final boolean light;
    final int background;
    final int bottom;
    final int card;
    final int sheet;
    final int border;
    final int text;
    final int muted;
    final int accent;
    final int tint;
    final int primary;
    final int onPrimary;
    final int input;
    final int positive;
    final int positiveFill;

    private VeilTheme(boolean light) {
        this.light = light;
        background = light ? 0xFFEAE0F8 : 0xFF25173A;
        bottom = light ? 0xFFF7F3FB : 0xFF130F1E;
        card = light ? 0xFFFFFBFE : 0xFF1D162A;
        sheet = light ? 0xFFFAF6FD : 0xFF20172E;
        border = light ? 0xFFE2D4EF : 0xFF3D2F4D;
        text = light ? 0xFF281A3B : 0xFFF8F2FF;
        muted = light ? 0xFF635373 : 0xFFC2B2D3;
        accent = light ? 0xFF6537A7 : 0xFFE1C4FC;
        tint = light ? 0xFFEBDEF8 : 0xFF332548;
        primary = light ? 0xFF6034A5 : 0xFFDDBFFA;
        onPrimary = light ? 0xFFFFFFFF : 0xFF251437;
        input = light ? 0xFFF1EBF8 : 0xFF1A1324;
        positive = light ? 0xFF186047 : 0xFF9FE8CA;
        positiveFill = light ? 0xFFD8F1E7 : 0xFF1C372F;
    }

    static VeilTheme read(Context context) {
        return new VeilTheme(isLight(selection(context), context.getResources().getConfiguration().uiMode));
    }

    static int selection(Context context) {
        SharedPreferences prefs = preferences(context);
        if (prefs.contains(MODE)) return prefs.getInt(MODE, SYSTEM);
        if (prefs.contains(LIGHT)) return prefs.getBoolean(LIGHT, false) ? VEIL : DUSK;
        return SYSTEM;
    }

    static boolean isLight(int selection, int uiMode) {
        return selection == SYSTEM ? (uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                != android.content.res.Configuration.UI_MODE_NIGHT_YES : selection == VEIL;
    }

    static void save(Context context, int mode) {
        preferences(context).edit().putInt(MODE, mode).remove(LIGHT).apply();
        VeilWidget.refresh(context);
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    static int dp(Context context, float dp) {
        return Math.round(dp * context.getResources().getDisplayMetrics().density);
    }

    GradientDrawable shape(Context context, int fill, int radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(context, radius));
        return drawable;
    }

    GradientDrawable surface(Context context, int fill, int radius) {
        GradientDrawable drawable = shape(context, fill, radius);
        drawable.setStroke(dp(context, 1), border);
        return drawable;
    }

    RippleDrawable ripple(Context context, int fill, int radius) {
        int touch = light ? 0x236537A7 : 0x2CE1C4FC;
        return new RippleDrawable(ColorStateList.valueOf(touch), shape(context, fill, radius),
                shape(context, Color.WHITE, radius));
    }
}
