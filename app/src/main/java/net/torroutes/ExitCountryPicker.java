package net.torroutes;

import android.app.Activity;
import android.content.Context;
import android.content.pm.PackageManager;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.accessibility.AccessibilityNodeInfo;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.TextView;
import android.widget.Toast;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

final class ExitCountryPicker {
    private ExitCountryPicker() {}

    static String label(Context context, String code) {
        return code == null ? context.getString(R.string.auto) : new Locale("", code).getDisplayCountry(AppLanguage.locale(context));
    }

    private static final class Option {
        final String code;
        final String name;
        final String searchText;

        Option(Context context, Locale locale, String code) {
            this.code = code;
            name = label(context, code);
            searchText = (code == null ? name : name + " " + code).toLowerCase(locale);
        }
    }

    static void show(Activity owner, Rules rules, String key, boolean app, String title, Runnable onChanged) {
        show(owner, rules, key, app, title, code -> {
            rules.setExitCountry(key, app, code);
            onChanged.run();
        });
    }

    static void forGroup(Activity owner, Rules rules, boolean apps, String title, java.util.function.Consumer<String> apply) {
        show(owner, rules, null, apps, title, apply);
    }

    private static void show(Activity owner, Rules rules, String key, boolean app, String title,
                             java.util.function.Consumer<String> apply) {
        String selected = key == null ? "" : rules.exitCountry(key, app);
        Locale locale = AppLanguage.locale(owner);
        List<Option> options = new ArrayList<>();
        for (String code : Locale.getISOCountries()) options.add(new Option(owner, locale, code));
        Comparator<Option> alphabetical = Comparator.comparing(option -> option.name, Collator.getInstance(locale));
        Option auto = new Option(owner, locale, null);
        Map<String, Long> latencies = new HashMap<>(ExitLatency.snapshot());
        java.util.Set<String> favorites = rules.favorites();

        VeilTheme theme = VeilTheme.read(owner);
        VeilSheet dialog = new VeilSheet(owner, theme, R.string.exit_country, false);
        LinearLayout body = dialog.body();
        LinearLayout target = new LinearLayout(owner);
        target.setGravity(Gravity.CENTER_VERTICAL);
        ImageView targetIcon = new ImageView(owner);
        targetIcon.setImageDrawable(targetIcon(owner, theme, key, app));
        targetIcon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        target.addView(targetIcon, new LinearLayout.LayoutParams(dp(owner, 22), dp(owner, 22)));
        TextView targetName = VeilSheet.label(owner, title, 14, theme.accent, true);
        targetName.setMaxLines(2);
        targetName.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams targetParams = new LinearLayout.LayoutParams(0, -2, 1);
        targetParams.setMarginStart(dp(owner, 8));
        target.addView(targetName, targetParams);
        body.addView(target, spacing(owner, 0, 9));

        TextView info = VeilSheet.label(owner, owner.getString(R.string.country_picker_help) + "\n"
                + owner.getString(R.string.auto_help) + "\n"
                + owner.getString(app ? R.string.country_app_help : R.string.country_site_help), 13, theme.muted, false);
        body.addView(info, spacing(owner, 0, 12));

        EditText search = new EditText(owner);
        search.setHorizontalScrollBarEnabled(false);
        search.setSingleLine(true);
        search.setTextSize(14);
        search.setTextColor(theme.text);
        search.setHintTextColor(theme.muted);
        search.setHint(owner.getText(R.string.country_search));
        search.setMinimumHeight(dp(owner, 48));
        search.setPaddingRelative(dp(owner, 11), dp(owner, 7), dp(owner, 11), dp(owner, 7));
        search.setBackground(theme.surface(owner, theme.input, 13));
        search.setCompoundDrawablesRelative(new RouteGlyph(RouteGlyph.SEARCH, theme.accent, dp(owner, 20)), null, null, null);
        search.setCompoundDrawablePadding(dp(owner, 9));
        body.addView(search, spacing(owner, 0, 10));

        TextView sort = VeilSheet.label(owner, owner.getText(R.string.favorite_order), 13, theme.accent, true);
        body.addView(sort, spacing(owner, 0, 7));
        TextView progress = VeilSheet.label(owner, "", 12, theme.muted, false);
        progress.setMaxLines(2);
        progress.setVisibility(View.GONE);
        body.addView(progress, spacing(owner, 0, 6));

        ListView list = new ListView(owner);
        list.setHorizontalScrollBarEnabled(false);
        list.setDivider(null);
        list.setCacheColorHint(Color.TRANSPARENT);
        list.setSelector(android.R.color.transparent);
        list.setChoiceMode(ListView.CHOICE_MODE_SINGLE);
        body.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        body.addOnLayoutChangeListener((view, l, t, r, b, oldL, oldT, oldR, oldB) -> {
            int height = b - t;
            info.setVisibility(height >= dp(owner, 310) ? View.VISIBLE : View.GONE);
            target.setVisibility(height >= dp(owner, 200) ? View.VISIBLE : View.GONE);
            sort.setVisibility(height >= dp(owner, 185) ? View.VISIBLE : View.GONE);
        });

        java.util.function.Consumer<Option> select = option -> {
            try {
                apply.accept(option.code);
                dialog.dismiss();
            } catch (IllegalArgumentException e) {
                Toast.makeText(owner, UiMessages.display(owner, e.getMessage()), Toast.LENGTH_SHORT).show();
            }
        };
        List<Option> visible = new ArrayList<>();
        Runnable[] reorder = new Runnable[1];
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return visible.size(); }
            @Override public Option getItem(int position) { return visible.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                CountryRow row = convertView instanceof CountryRow ? (CountryRow) convertView : new CountryRow(owner, theme);
                Option option = getItem(position);
                row.bind(option, latencies.get(option.code), Objects.equals(option.code, selected));
                row.bindFavorite(option, favorites.contains(option.code), () -> {
                    rules.toggleFavorite(option.code);
                    favorites.clear();
                    favorites.addAll(rules.favorites());
                    reorder[0].run();
                    list.setSelection(0);
                });
                row.setOnClickListener(view -> select.accept(option));
                return row;
            }
        };
        list.setAdapter(adapter);
        Runnable filter = () -> {
            String query = search.getText().toString().trim().toLowerCase(locale);
            int firstPosition = list.getFirstVisiblePosition();
            Option first = firstPosition > 0 && firstPosition < visible.size() ? visible.get(firstPosition) : null;
            visible.clear();
            options.sort(Comparator.comparing((Option option) -> !favorites.contains(option.code))
                    .thenComparingLong(option -> latencies.getOrDefault(option.code, Long.MAX_VALUE))
                    .thenComparing(alphabetical));
            if (auto.searchText.contains(query)) visible.add(auto);
            for (Option option : options) {
                if (option.searchText.contains(query)) visible.add(option);
            }
            list.clearChoices();
            adapter.notifyDataSetChanged();
            for (int i = 0; i < visible.size(); i++) {
                if (Objects.equals(visible.get(i).code, selected)) {
                    list.setItemChecked(i, true);
                    break;
                }
            }
            int position = visible.indexOf(first);
            if (position >= 0) list.setSelection(position);
        };
        reorder[0] = filter;
        search.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { filter.run(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        filter.run();

        list.setOnItemClickListener((parent, row, position, id) -> select.accept(visible.get(position)));

        Handler handler = new Handler(Looper.getMainLooper());
        ExitLatency.Survey[] survey = {RouteVpn.currentSurvey()};
        Button measure = dialog.addAction(R.string.measure_exit_latency, true, null);
        if (Traffic.privateMode) {
            measure.setVisibility(View.GONE);
            sort.setText(R.string.private_empty);
        }
        measure.setCompoundDrawablesRelative(new RouteGlyph(RouteGlyph.PULSE, theme.onPrimary, dp(owner, 18)), null, null, null);
        measure.setCompoundDrawablePadding(dp(owner, 4));
        measure.setOnClickListener(view -> {
            survey[0] = RouteVpn.measureExitLatency();
            if (survey[0] == null) {
                Toast.makeText(owner, R.string.country_latency_requires_tor, Toast.LENGTH_SHORT).show();
                return;
            }
            progress.setText(R.string.country_latency_preparing);
            progress.setVisibility(View.VISIBLE);
            view.setEnabled(false);
        });
        dialog.addAction(R.string.cancel, false, dialog::dismiss);
        Runnable refresh = new Runnable() {
            @Override public void run() {
                if (!dialog.isShowing() || owner.isDestroyed()) return;
                Map<String, Long> current = ExitLatency.snapshot();
                if (!current.equals(latencies)) {
                    latencies.clear();
                    latencies.putAll(current);
                    filter.run();
                }
                ExitLatency.Survey active = survey[0];
                if (active != null && !Traffic.privateMode) {
                    measure.setEnabled(active.done);
                    progress.setVisibility(View.VISIBLE);
                }
                if (active != null) {
                    if (active.done) {
                        String winner = active.fastest();
                        progress.setText(winner == null ? owner.getString(R.string.country_latency_failed)
                                : owner.getString(R.string.fastest_exit, label(owner, winner)));
                        survey[0] = null;
                        measure.setEnabled(true);
                    } else {
                        int count = active.total;
                        progress.setText(count == 0 ? owner.getString(R.string.country_latency_preparing)
                                : owner.getString(R.string.country_latency_progress, active.completed, count));
                    }
                }
                handler.postDelayed(this, 1_000);
            }
        };
        dialog.setOnDismissListener(ignored -> {
            handler.removeCallbacks(refresh);
        });
        body.setFocusableInTouchMode(true);
        body.requestFocus();
        dialog.show();
        handler.postDelayed(refresh, 1_000);
    }

    private static Drawable targetIcon(Context context, VeilTheme theme, String key, boolean app) {
        if (app && key != null) {
            try {
                return context.getPackageManager().getApplicationIcon(key);
            } catch (PackageManager.NameNotFoundException ignored) {}
        }
        return new RouteGlyph(RouteGlyph.COUNTRY, theme.accent, dp(context, 22));
    }

    private static LinearLayout.LayoutParams spacing(Context context, int top, int bottom) {
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.topMargin = dp(context, top);
        params.bottomMargin = dp(context, bottom);
        return params;
    }

    private static int dp(Context context, float value) { return VeilTheme.dp(context, value); }

    private static final class CountryRow extends FrameLayout {
        private final LinearLayout surface;
        private final VeilTheme theme;
        private final TextView code;
        private final TextView name;
        private final TextView latency;
        private final RadioButton indicator;
        private final TextView favorite;
        private boolean checked;

        CountryRow(Context context, VeilTheme theme) {
            super(context);
            this.theme = theme;
            setPadding(0, 0, 0, dp(context, 6));
            setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            setAccessibilityDelegate(new View.AccessibilityDelegate() {
                @Override public void onInitializeAccessibilityNodeInfo(View host, AccessibilityNodeInfo info) {
                    super.onInitializeAccessibilityNodeInfo(host, info);
                    info.setClassName(RadioButton.class.getName());
                    info.setCheckable(true);
                    info.setChecked(checked);
                }
            });
            surface = new LinearLayout(context);
            surface.setGravity(Gravity.CENTER_VERTICAL);
            surface.setMinimumHeight(dp(context, 46));
            surface.setPaddingRelative(dp(context, 10), dp(context, 5), dp(context, 7), dp(context, 5));
            surface.setForeground(theme.ripple(context, Color.TRANSPARENT, 13));
            addView(surface, new FrameLayout.LayoutParams(-1, -2));

            code = VeilSheet.label(context, "", 11, theme.accent, true);
            code.setGravity(Gravity.CENTER);
            code.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams badge = new LinearLayout.LayoutParams(dp(context, 31), dp(context, 27));
            badge.setMarginEnd(dp(context, 8));
            surface.addView(code, badge);
            name = VeilSheet.label(context, "", 15, theme.text, true);
            name.setMaxLines(2);
            name.setEllipsize(TextUtils.TruncateAt.END);
            name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            surface.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            latency = VeilSheet.label(context, "", 13, theme.muted, false);
            latency.setSingleLine(true);
            latency.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams measurement = new LinearLayout.LayoutParams(-2, -2);
            measurement.setMarginStart(dp(context, 6));
            surface.addView(latency, measurement);
            favorite = VeilSheet.label(context, "", 23, theme.accent, false);
            favorite.setGravity(Gravity.CENTER);
            favorite.setFocusable(true);
            favorite.setBackground(theme.ripple(context, Color.TRANSPARENT, 22));
            surface.addView(favorite, new LinearLayout.LayoutParams(dp(context, 46), dp(context, 46)));

            indicator = new RadioButton(context);
            indicator.setClickable(false);
            indicator.setFocusable(false);
            indicator.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            indicator.setMinimumWidth(0);
            indicator.setMinimumHeight(0);
            indicator.setPadding(0, 0, 0, 0);
            indicator.setGravity(Gravity.CENTER_VERTICAL);
            indicator.setButtonTintList(new ColorStateList(new int[][] {{android.R.attr.state_checked}, {}},
                    new int[] {theme.accent, theme.muted}));
            LinearLayout.LayoutParams selection = new LinearLayout.LayoutParams(dp(context, 28), dp(context, 30));
            selection.setMarginStart(dp(context, 2));
            surface.addView(indicator, selection);
        }

        void bindFavorite(Option option, boolean saved, Runnable toggle) {
            favorite.setVisibility(option.code == null ? GONE : VISIBLE);
            favorite.setText(saved ? "★" : "☆");
            favorite.setTextColor(saved ? theme.accent : theme.muted);
            favorite.setSelected(saved);
            String label = getContext().getString(saved ? R.string.favorite_remove : R.string.favorite_add, option.name);
            favorite.setContentDescription(label);
            favorite.setTooltipText(label);
            favorite.setOnClickListener(view -> toggle.run());
        }

        void bind(Option option, Long millis, boolean selected) {
            Context context = getContext();
            checked = selected;
            GradientDrawable background = theme.surface(context, selected ? theme.tint : theme.card, 13);
            if (selected) background.setStroke(dp(context, 1), theme.accent);
            surface.setBackground(background);
            code.setText(option.code);
            code.setBackground(option.code == null ? null : theme.shape(context, theme.tint, 8));
            code.setCompoundDrawablesRelative(option.code == null
                    ? new RouteGlyph(RouteGlyph.COUNTRY, theme.accent, dp(context, 21)) : null, null, null, null);
            name.setText(option.name);
            String measurement = millis == null ? "–" : context.getString(R.string.sheet_latency_value, millis);
            latency.setText(measurement);
            latency.setVisibility(option.code == null ? View.GONE : View.VISIBLE);
            indicator.setChecked(selected);
            setContentDescription(option.code == null ? option.name : option.name + " · " + option.code + " · " + measurement);
        }
    }
}
