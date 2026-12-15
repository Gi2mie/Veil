package net.torroutes;

import android.app.Activity;
import android.app.LocaleManager;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;
import android.os.LocaleList;

import java.util.Locale;

final class AppLanguage {
    static final String[] TAGS = {"", "ru", "en", "zh-Hans", "ja"};
    private static final String PREFERENCES = "language";
    private static final String OVERRIDE = "override";

    private AppLanguage() {}

    static String[] labels(Context context) {
        return new String[]{context.getString(R.string.language_system), "Русский", "English", "简体中文", "日本語"};
    }

    static int selection(Context context) {
        String saved = Build.VERSION.SDK_INT >= 33
                ? context.getSystemService(LocaleManager.class).getApplicationLocales().toLanguageTags()
                : legacyTag(context);
        Locale locale = saved.isEmpty() ? null : LocaleList.forLanguageTags(saved).get(0);
        if (locale == null) return 0;
        for (int i = 1; i < TAGS.length; i++) {
            Locale available = Locale.forLanguageTag(TAGS[i]);
            if (available.getLanguage().equals(locale.getLanguage())) return i;
        }
        return 0;
    }

    static void select(Activity activity, int selection) {
        String tag = TAGS[selection];
        if (Build.VERSION.SDK_INT >= 33) {
            activity.getSystemService(LocaleManager.class).setApplicationLocales(LocaleList.forLanguageTags(tag));
        } else if (!tag.equals(legacyTag(activity))) {
            activity.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).edit().putString(OVERRIDE, tag).apply();
            RouteVpn.refreshLabels();
            VeilWidget.refresh(activity);
            activity.recreate();
        }
    }

    static Context wrap(Context context) {
        if (Build.VERSION.SDK_INT >= 33) return context;
        String tag = legacyTag(context);
        if (tag.isEmpty()) return context;
        Configuration config = new Configuration();
        config.setLocales(LocaleList.forLanguageTags(tag));
        return context.createConfigurationContext(config);
    }

    static Locale locale(Context context) {
        return context.getResources().getConfiguration().getLocales().get(0);
    }

    private static String legacyTag(Context context) {
        return context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE).getString(OVERRIDE, "");
    }
}
