package net.torroutes;

import android.Manifest;
import android.app.Activity;
import android.app.StatusBarManager;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.res.ColorStateList;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.RadioButton;
import android.widget.RadioGroup;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.Collator;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;

public final class MainActivity extends Activity {
    private static final int BACK = 0xFF100B21;
    private static final int CARD = 0xFF211737;
    private static final int BORDER = 0xFF3B285B;
    private static final int TEXT = 0xFFF7F2FF;
    private static final int MUTED = 0xFFC3B4E1;
    private static final int LAVENDER = 0xFFDAC6FF;
    private static final int BRAND = 0xFFB986FF;
    private static final int CONNECTED = 0xFFE5D1FF;
    private static final int INK = 0xFF21113D;
    private static final int ACTIVE = 0xFF362052;
    private static final int HIGHLIGHT = 0xFF4A2E70;
    private static final int HOME = 0;
    private static final int RULES = 1;
    private static final int ROUTES = 2;
    private static final int SETTINGS = 3;
    private static final int[] TABS = {R.string.home, R.string.rules, R.string.routes, R.string.settings};
    private static final int[] TAB_ICONS = {RouteGlyph.HOME, RouteGlyph.RULES, RouteGlyph.ROUTES, RouteGlyph.SETTINGS};
    private static final String BROWSER = Rules.TOR_BROWSER;
    private static final String BROWSER_ALPHA = "org.torproject.torbrowser_alpha";
    private static final int VPN_REQUEST = 7;
    private static final int EXPORT_SETTINGS = 12;
    private static final int IMPORT_SETTINGS = 13;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, TextView> latencyLabels = new HashMap<>();
    private Rules rules;
    private LinearLayout root;
    private LinearLayout tabBar;
    private TabSwipeFrame swipeStage;
    private LinearLayout ruleNav;
    private LinearLayout body;
    private LinearLayout appsPage;
    private LinearLayout appsLoading;
    private TextView appsEmpty;
    private ListView appsList;
    private AppsAdapter appsAdapter;
    private View home;
    private VeilBackdrop homeBackdrop;
    private ScrollView scroll;
    private ImageView headerLogo;
    private TextView sectionTitle;
    private TextView tagline;
    private TextView status;
    private TextView statusTag;
    private ImageButton action;
    private int powerGlyphSize;
    private TextView bridgeDescription;
    private TextView caption;
    private int tab;
    private boolean siteRules;
    private int shownTraffic = -1;
    private boolean wasRunning;
    private boolean wasReady;
    private long connectionPreviewUntil;
    private String filter = "";
    private List<InstalledApp> installedApps;
    private Set<String> installedBrowsers = Collections.emptySet();
    private boolean loadingApps;
    private final Runnable refreshAppRows = this::refreshAppRows;

    private static final class InstalledApp {
        final String packageName;
        final String label;
        final Drawable icon;

        InstalledApp(String packageName, String label, Drawable icon) {
            this.packageName = packageName;
            this.label = label;
            this.icon = icon;
        }
    }

    private final Runnable refresh = new Runnable() {
        public void run() {
            sync();
            handler.postDelayed(this, 750);
        }
    };

    @Override protected void attachBaseContext(Context context) {
        super.attachBaseContext(AppLanguage.wrap(context));
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        rules = new Rules(this);
        if (state != null) {
            tab = state.getInt("section", HOME);
            siteRules = state.getBoolean("siteRules");
            filter = state.getString("appFilter", "");
        }
        build();
        showTab(tab);
        if (VpnTile.consumeSetup(getIntent())) {
            startFromTile(getIntent());
        } else if (Intent.ACTION_SEND.equals(getIntent().getAction())) {
            receiveBridgeText(getIntent());
        }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (VpnTile.consumeSetup(intent)) startFromTile(intent);
        else if (Intent.ACTION_SEND.equals(intent.getAction())) receiveBridgeText(intent);
    }

    private void startFromTile(Intent intent) {
        intent.setAction(null);
        handler.post(() -> {
            if (!Traffic.running) toggle();
        });
    }

    @Override protected void onResume() {
        super.onResume();
        homeBackdrop.setResumed(true);
        refreshInstalledApps();
        if (tab == RULES && siteRules) buildSites();
        updateConfigSummary();
        handler.removeCallbacks(refresh);
        handler.post(refresh);
    }

    @Override protected void onPause() {
        super.onPause();
        swipeStage.finishMotion();
        handler.removeCallbacks(refreshAppRows);
        homeBackdrop.setResumed(false);
        handler.removeCallbacks(refresh);
    }

    @Override protected void onSaveInstanceState(Bundle output) {
        output.putInt("section", tab);
        output.putBoolean("siteRules", siteRules);
        output.putString("appFilter", filter);
        super.onSaveInstanceState(output);
    }

    private void build() {
        root = column();
        root.setBackgroundColor(BACK);
        root.setFocusableInTouchMode(true);
        setContentView(root);

        LinearLayout header = column();
        header.setPadding(dp(22), dp(12), dp(22), dp(11));
        LinearLayout titleRow = row();
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        headerLogo = new ImageView(this);
        headerLogo.setImageDrawable(new VeilMark(this));
        headerLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        headerLogo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int logoSize = dp(38);
        int logoGap = dp(11);
        LinearLayout.LayoutParams logoLayout = new LinearLayout.LayoutParams(logoSize, logoSize);
        logoLayout.setMarginEnd(logoGap);
        titleRow.addView(headerLogo, logoLayout);
        sectionTitle = text(getString(R.string.veil_name), 31, BRAND, true);
        sectionTitle.setAccessibilityHeading(true);
        titleRow.addView(sectionTitle, weighted());
        header.addView(titleRow, match());
        tagline = text(getString(R.string.veil_tagline), 13, MUTED, false);
        tagline.setLetterSpacing(0.025f);
        tagline.setPaddingRelative(logoSize + logoGap, 0, 0, 0);
        header.addView(tagline, margins(0, 2, 0));
        root.addView(header, match());

        ruleNav = column();
        ruleNav.setPadding(dp(20), dp(2), dp(20), dp(10));
        root.addView(ruleNav, match());

        swipeStage = new TabSwipeFrame(this,
                step -> tab + step >= HOME && tab + step < TABS.length,
                step -> showTab(tab + step),
                () -> tab == HOME ? home : showingApps() ? appsPage : scroll,
                page -> page == home || page == appsPage);
        root.addView(swipeStage, new LinearLayout.LayoutParams(-1, 0, 1));
        home = connectionHome();
        swipeStage.addView(home, new FrameLayout.LayoutParams(-1, -1));

        scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setPadding(dp(20), 0, dp(20), dp(14));
        body = column();
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        swipeStage.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        buildApps();
        swipeStage.addView(appsPage, new FrameLayout.LayoutParams(-1, -1));

        root.addView(divider(), new LinearLayout.LayoutParams(-1, dp(1)));
        tabBar = row();
        tabBar.setPadding(dp(8), dp(3), dp(8), dp(2));
        root.addView(tabBar, match());
        root.requestFocus();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (swipeStage != null && swipeStage.handleSwipe(event, canceled -> super.dispatchTouchEvent(canceled))) {
            return true;
        }
        return super.dispatchTouchEvent(event);
    }

    private View connectionHome() {
        FrameLayout scene = new FrameLayout(this);
        homeBackdrop = new VeilBackdrop(this);
        scene.addView(homeBackdrop, new FrameLayout.LayoutParams(-1, -1));
        ScrollView viewport = new ScrollView(this);
        viewport.setFillViewport(true);
        viewport.setVerticalScrollBarEnabled(false);
        scene.addView(viewport, new FrameLayout.LayoutParams(-1, -1));
        LinearLayout center = column();
        center.setGravity(Gravity.CENTER);
        center.setPadding(dp(16), dp(12), dp(16), dp(28));
        viewport.addView(center, new ScrollView.LayoutParams(-1, -2));

        int width = getResources().getConfiguration().screenWidthDp;
        boolean landscape = getResources().getConfiguration().orientation == Configuration.ORIENTATION_LANDSCAPE;
        int dial = Math.max(144, Math.min(landscape ? 184 : 246, width - 36));
        FrameLayout rings = new FrameLayout(this);
        center.addView(rings, new LinearLayout.LayoutParams(dp(dial), dp(dial)));
        View outer = new View(this);
        outer.setBackground(oval(0x25362265, 0x87594092));
        rings.addView(outer, new FrameLayout.LayoutParams(-1, -1));
        View inner = new View(this);
        inner.setBackground(oval(0x65331961, 0x929B70E5));
        rings.addView(inner, new FrameLayout.LayoutParams(dp(dial - 22), dp(dial - 22), Gravity.CENTER));

        int buttonDiameter = dial - 50;
        powerGlyphSize = dp(Math.round(buttonDiameter * 0.49f));
        action = new ImageButton(this);
        action.setId(View.generateViewId());
        action.setScaleType(ImageView.ScaleType.CENTER);
        action.setPadding(0, 0, 0, 0);
        action.setStateListAnimator(null);
        action.setBackgroundTintList(null);
        action.setOnClickListener(view -> toggle());
        rings.addView(action, new FrameLayout.LayoutParams(dp(buttonDiameter), dp(buttonDiameter), Gravity.CENTER));

        statusTag = text("", 22, TEXT, true);
        statusTag.setGravity(Gravity.CENTER);
        statusTag.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        center.addView(statusTag, margins(0, landscape ? 12 : 25, 0));
        status = text("", 14, MUTED, false);
        status.setGravity(Gravity.CENTER);
        status.setMaxWidth(dp(300));
        center.addView(status, margins(0, 4, 0));
        return scene;
    }

    private void showRuleList(boolean sites) {
        siteRules = sites;
        showTab(RULES);
    }

    private void showTab(int selected) {
        swipeStage.finishMotion();
        tab = selected;
        boolean isHome = tab == HOME;
        sectionTitle.setText(isHome ? getString(R.string.veil_name) : getString(TABS[tab]));
        sectionTitle.setTextColor(isHome ? BRAND : TEXT);
        headerLogo.setVisibility(isHome ? View.VISIBLE : View.GONE);
        tagline.setVisibility(isHome ? View.VISIBLE : View.GONE);
        home.setVisibility(isHome ? View.VISIBLE : View.GONE);
        appsPage.setVisibility(showingApps() ? View.VISIBLE : View.GONE);
        scroll.setVisibility(isHome || showingApps() ? View.GONE : View.VISIBLE);
        ruleNav.setVisibility(tab == RULES ? View.VISIBLE : View.GONE);
        tabBar.removeAllViews();
        for (int i = 0; i < TABS.length; i++) {
            int destination = i;
            int tint = tab == i ? LAVENDER : MUTED;
            TextView label = button(getString(TABS[i]), Color.TRANSPARENT, tint);
            label.setTextSize(11);
            label.setPadding(0, dp(8), 0, dp(4));
            label.setCompoundDrawables(null, new RouteGlyph(TAB_ICONS[i], tint, dp(22)), null, null);
            label.setCompoundDrawablePadding(dp(4));
            label.setSelected(i == tab);
            label.setOnClickListener(v -> showTab(destination));
            tabBar.addView(label, new LinearLayout.LayoutParams(0, dp(60), 1));
        }
        refreshRuleNav();
        scroll.scrollTo(0, 0);
        body.removeAllViews();
        bridgeDescription = null;
        latencyLabels.clear();
        if (tab == RULES) {
            if (siteRules) buildSites();
            else populateApps();
        } else if (tab == ROUTES) {
            buildTraffic();
        } else if (tab == SETTINGS) {
            buildSettingsPage();
        }
        updateConfigSummary();
        sync();
    }

    private void refreshRuleNav() {
        ruleNav.removeAllViews();
        caption = null;
        if (tab != RULES) return;
        LinearLayout choices = row();
        choices.setPadding(dp(3), dp(3), dp(3), dp(3));
        choices.setBackground(shape(CARD, 16));
        String[] names = {getString(R.string.apps), getString(R.string.sites)};
        for (int i = 0; i < names.length; i++) {
            boolean sites = i == 1;
            boolean selected = sites == siteRules;
            TextView target = button(names[i], selected ? HIGHLIGHT : Color.TRANSPARENT, selected ? TEXT : MUTED);
            target.setSelected(selected);
            target.setOnClickListener(view -> showRuleList(sites));
            choices.addView(target, weighted());
        }
        ruleNav.addView(choices, match());
        caption = text("", 12, MUTED, false);
        ruleNav.addView(caption, margins(2, 7, 0));
    }

    @Override public void onBackPressed() {
        if (tab != HOME) showTab(HOME);
        else super.onBackPressed();
    }

    private void buildApps() {
        appsPage = column();
        appsPage.setPadding(dp(20), 0, dp(20), 0);
        EditText search = input(getString(R.string.find_app));
        search.setSingleLine(true);
        search.setMinimumHeight(dp(48));
        search.setText(filter);
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                filter = s.toString();
                populateApps();
            }
            public void afterTextChanged(Editable s) {}
        });
        appsPage.addView(search, margins(0, 0, 9));
        FrameLayout content = new FrameLayout(this);
        appsPage.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        appsList = new ListView(this);
        appsList.setDivider(null);
        appsList.setPadding(0, 0, 0, dp(14));
        appsList.setClipToPadding(false);
        appsAdapter = new AppsAdapter();
        appsList.setAdapter(appsAdapter);
        content.addView(appsList, new FrameLayout.LayoutParams(-1, -1));

        appsLoading = column();
        appsLoading.setGravity(Gravity.CENTER);
        ProgressBar spinner = new ProgressBar(this);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(LAVENDER));
        spinner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        appsLoading.addView(spinner, new LinearLayout.LayoutParams(dp(32), dp(32)));
        TextView loading = text(getString(R.string.apps_loading), 14, MUTED, false);
        loading.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        appsLoading.addView(loading, margins(0, 12, 0));
        content.addView(appsLoading, new FrameLayout.LayoutParams(-1, dp(132)));
        appsEmpty = empty(getString(R.string.apps_empty));
        appsEmpty.setVisibility(View.GONE);
        content.addView(appsEmpty, new FrameLayout.LayoutParams(-1, -2));
    }

    private boolean showingApps() {
        return tab == RULES && !siteRules;
    }

    private void refreshInstalledApps() {
        if (loadingApps) return;
        loadingApps = true;
        new Thread(() -> {
            PackageManager manager = getPackageManager();
            Intent launcher = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
            Set<String> seen = new HashSet<>();
            List<InstalledApp> loaded = new ArrayList<>();
            for (ResolveInfo info : manager.queryIntentActivities(launcher, 0)) {
                String name = info.activityInfo.packageName;
                if (Rules.isExcluded(name) || !seen.add(name)) continue;
                try {
                    loaded.add(new InstalledApp(name, info.loadLabel(manager).toString(), info.loadIcon(manager)));
                } catch (RuntimeException e) {
                    android.util.Log.d("TorRoutes", "App disappeared while loading its icon", e);
                }
            }
            Collator order = Collator.getInstance(getResources().getConfiguration().getLocales().get(0));
            loaded.sort(Comparator.comparing(app -> app.label, order));
            Set<String> browsers = rules.browsers();
            handler.post(() -> {
                loadingApps = false;
                if (isDestroyed()) return;
                installedApps = loaded;
                installedBrowsers = browsers;
                updateConfigSummary();
                if (showingApps()) populateApps();
            });
        }, "routes-app-list").start();
    }

    private void populateApps() {
        if (showingApps() && !handler.hasCallbacks(refreshAppRows)) handler.post(refreshAppRows);
    }

    private void refreshAppRows() {
        if (!showingApps()) return;
        if (swipeStage.isInMotion()) {
            handler.postDelayed(refreshAppRows, 32);
            return;
        }
        appsLoading.setVisibility(installedApps == null ? View.VISIBLE : View.GONE);
        if (installedApps == null) {
            return;
        }
        String query = filter.toLowerCase(Locale.ROOT).trim();
        List<Traffic.Entry> entries = Traffic.latest();
        Map<String, Integer> modes = rules.appModes(installedBrowsers);
        Rules.ExitCountries countries = rules.exitCountries();
        List<AppItem> listed = new ArrayList<>();
        List<AppItem> remaining = new ArrayList<>();
        for (InstalledApp info : installedApps) {
            String name = info.packageName;
            if (!info.label.toLowerCase(Locale.ROOT).contains(query) && !name.contains(query)) continue;
            int mode = modes.getOrDefault(name, 0);
            String detail = modeName(mode);
            String recent = null;
            if (mode != 0) detail = getString(R.string.app_mode_exit, detail, ExitCountryPicker.label(this, countries.forApp(name)));
            if (mode != 0 && Traffic.running) {
                recent = getString(R.string.waiting_traffic);
                for (Traffic.Entry entry : entries) {
                    if (!entry.tor || !Rules.ownsApp(entry.owner, name)) continue;
                    recent = getString(R.string.last_exit, routeText(entry));
                    break;
                }
            }
            (mode != 0 ? listed : remaining).add(new AppItem(info, mode, detail, recent));
        }
        List<AppItem> items = new ArrayList<>(listed.size() + remaining.size() + 2);
        if (!listed.isEmpty()) {
            items.add(new AppItem(null, 0, getString(R.string.apps_in_vpn), null));
            items.addAll(listed);
        }
        if (!remaining.isEmpty()) {
            items.add(new AppItem(null, 0, getString(R.string.apps_other), null));
            items.addAll(remaining);
        }
        appsEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        appsAdapter.update(items);
        updateAppLatencies();
    }

    private static final class AppItem {
        final InstalledApp app;
        final int mode;
        final String detail;
        final String recent;

        AppItem(InstalledApp app, int mode, String detail, String recent) {
            this.app = app;
            this.mode = mode;
            this.detail = detail;
            this.recent = recent;
        }

        boolean sameContent(AppItem other) {
            return app == other.app && mode == other.mode && detail.equals(other.detail)
                    && Objects.equals(recent, other.recent);
        }
    }

    private final class AppsAdapter extends BaseAdapter {
        private List<AppItem> items = Collections.emptyList();
        private boolean running;
        private boolean ready;

        void update(List<AppItem> updated) {
            boolean different = running != Traffic.running || ready != torReady() || items.size() != updated.size();
            for (int i = 0; !different && i < items.size(); i++) {
                different = !items.get(i).sameContent(updated.get(i));
            }
            if (!different) return;
            items = updated;
            running = Traffic.running;
            ready = torReady();
            notifyDataSetChanged();
        }

        @Override public int getCount() { return items.size(); }
        @Override public AppItem getItem(int position) { return items.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public int getViewTypeCount() { return 2; }
        @Override public int getItemViewType(int position) { return getItem(position).app == null ? 0 : 1; }
        @Override public boolean areAllItemsEnabled() { return false; }
        @Override public boolean isEnabled(int position) { return getItem(position).app != null; }

        @Override public View getView(int position, View recycled, ViewGroup parent) {
            AppItem item = getItem(position);
            if (item.app == null) {
                TextView heading = recycled == null ? text("", 13, MUTED, true) : (TextView) recycled;
                heading.setPadding(dp(3), dp(6), 0, dp(8));
                heading.setAccessibilityHeading(true);
                setText(heading, item.detail);
                return heading;
            }
            AppRow row = recycled == null ? new AppRow() : (AppRow) recycled;
            row.bind(item, running, ready);
            return row;
        }
    }

    private final class AppRow extends LinearLayout {
        private final ImageView icon;
        private final TextView label;
        private final TextView detail;
        private final TextView recent;
        private final TextView latency;
        private final TextView action;
        private final TextView chevron;
        private AppItem item;

        AppRow() {
            super(MainActivity.this);
            setGravity(Gravity.CENTER_VERTICAL);
            setPadding(0, dp(9), 0, dp(9));
            setMinimumHeight(dp(68));
            setForeground(ripple(Color.TRANSPARENT, 16));
            setOnClickListener(v -> selectApp(item.app.packageName, item.app.label, item.mode));
            setFocusable(true);
            icon = new ImageView(MainActivity.this);
            LinearLayout.LayoutParams iconSize = new LinearLayout.LayoutParams(dp(37), dp(37));
            iconSize.setMarginEnd(dp(12));
            addView(icon, iconSize);
            LinearLayout lines = column();
            label = text("", 15, TEXT, true);
            detail = text("", 12, MUTED, false);
            recent = text("", 12, MUTED, false);
            latency = text("", 12, MUTED, false);
            lines.addView(label);
            lines.addView(detail);
            lines.addView(recent);
            lines.addView(latency);
            addView(lines, weighted());
            action = ruleAction("", "", () -> {
                if (torReady()) rotateExit(item.app.packageName, true);
                else if (!Traffic.running) chooseExitCountry(item.app.packageName, item.app.label, true);
            });
            addView(action);
            chevron = text("›", 22, MUTED, false);
            addView(chevron);
        }

        void bind(AppItem next, boolean running, boolean ready) {
            if (item == null || item.app != next.app) {
                Drawable source = next.app.icon;
                Drawable.ConstantState state = source == null ? null : source.getConstantState();
                icon.setImageDrawable(state == null ? source : state.newDrawable(getResources()));
            }
            item = next;
            setText(label, item.app.label);
            setText(detail, item.detail);
            recent.setVisibility(item.recent == null ? View.GONE : View.VISIBLE);
            latency.setVisibility(recent.getVisibility());
            if (item.recent != null) {
                setText(recent, item.recent);
                bindLatency(Traffic.capturing ? Traffic.latestLatencies() : Collections.emptyList());
            }
            boolean hasAction = item.mode != 0 && (ready || !running);
            action.setVisibility(hasAction ? View.VISIBLE : View.GONE);
            if (hasAction) {
                setText(action, ready ? getString(R.string.new_exit) : getString(R.string.country_action));
                action.setContentDescription(getString(ready ? R.string.app_new_exit : R.string.app_exit_country, item.app.label));
            }
            chevron.setVisibility(!running && item.mode == 0 ? View.VISIBLE : View.GONE);
        }

        void bindLatency(List<Traffic.Latency> samples) {
            if (item.recent != null) setText(latency, latencyText(samples, item.app.packageName, true));
        }
    }

    private void updateAppLatencies() {
        if (!showingApps() || swipeStage.isInMotion()) return;
        List<Traffic.Latency> latencies = Traffic.capturing ? Traffic.latestLatencies() : Collections.emptyList();
        for (int i = 0; i < appsList.getChildCount(); i++) {
            View child = appsList.getChildAt(i);
            if (child instanceof AppRow) ((AppRow) child).bindLatency(latencies);
        }
    }

    private void selectApp(String name, String label, int mode) {
        if (locked()) return;
        boolean browser = installedBrowsers.contains(name);
        String[] options = browser ? new String[]{rules.domains().isEmpty() ? getString(R.string.normal_connection) : getString(R.string.tor_site_list),
                getString(R.string.tor_all_tcp)} : new String[]{getString(R.string.normal_connection), getString(R.string.tor_all_tcp), getString(R.string.tor_site_list)};
        int picked = browser ? (mode == Rules.ALL ? 1 : 0) : mode;
        new AlertDialog.Builder(this).setTitle(label).setSingleChoiceItems(options, picked, (dialog, selected) -> {
            if (locked()) return;
            dialog.dismiss();
            if (selected == picked) return;
            rules.setAppMode(name, selected);
            populateApps();
            updateConfigSummary();
            sync();
            if (selected == Rules.DOMAINS && rules.domains().isEmpty()) showRuleList(true);
        }).setNegativeButton(getString(R.string.cancel), null).show();
    }

    private boolean torReady() {
        return Traffic.running && Traffic.status.startsWith("Tor подключён") &&
                !ExternalTor.READY_STATUS.equals(Traffic.status);
    }

    private TextView ruleAction(String label, String description, Runnable onClick) {
        TextView item = text(label, 13, LAVENDER, true);
        item.setGravity(Gravity.CENTER);
        item.setMinHeight(dp(48));
        item.setMinWidth(dp(48));
        item.setPadding(dp(10), 0, dp(10), 0);
        item.setBackground(ripple(Color.TRANSPARENT, 10));
        item.setContentDescription(description);
        item.setOnClickListener(view -> onClick.run());
        item.setFocusable(true);
        return item;
    }

    private void chooseExitCountry(String key, String label, boolean app) {
        if (locked()) return;
        ExitCountryPicker.show(this, rules, key, app, label, () -> {
            if (app) populateApps();
            else buildSites();
        });
    }

    private void rotateExit(String target, boolean app) {
        if (!torReady()) return;
        startService(new Intent(this, RouteVpn.class)
                .setAction(app ? RouteVpn.ROTATE_APP : RouteVpn.ROTATE_SITE)
                .putExtra(RouteVpn.ROTATE_TARGET, target));
        toast(app ? getString(R.string.app_new_exit_requested)
                : getString(R.string.site_new_exit_requested));
    }

    private void buildSites() {
        latencyLabels.clear();
        body.removeAllViews();
        TreeSet<String> domains = rules.domains();
        TextView add = button(getString(R.string.add_site), BORDER, LAVENDER);
        add.setOnClickListener(v -> addDomain());
        body.addView(add, margins(0, 0, 9));
        List<Traffic.Entry> entries = Traffic.latest();
        Rules.ExitCountries countries = rules.exitCountries();
        for (String domain : domains) {
            LinearLayout row = panelRow();
            LinearLayout labels = column();
            labels.addView(text(domain, 16, TEXT, true));
            boolean onion = domain.endsWith(".onion");
            labels.addView(text(onion ? getString(R.string.onion_service) : getString(R.string.site_exit, ExitCountryPicker.label(this, countries.forSite(domain))),
                    13, MUTED, false));
            Traffic.Entry latest = null;
            for (Traffic.Entry entry : entries) {
                if (entry.tor && domain.equals(Rules.matchingDomain(domains, entry.host))) {
                    latest = entry;
                    break;
                }
            }
            if (Traffic.running) {
                labels.addView(text(latest == null ? getString(R.string.waiting_traffic) : routeText(latest), 12, MUTED, false));
                addLatency(labels, domain);
            }
            row.addView(labels, weighted());
            if (!onion && !Traffic.running) {
                row.addView(ruleAction(getString(R.string.country_action), getString(R.string.app_exit_country, domain),
                        () -> chooseExitCountry(domain, domain, false)));
            }
            row.addView(ruleAction("⋮", getString(R.string.site_actions, domain), () -> showSiteActions(domain)));
            body.addView(row, margins(0, 0, 6));
        }
        if (domains.isEmpty()) body.addView(empty(getString(R.string.sites_empty)));
    }

    private void showSiteActions(String domain) {
        List<String> labels = new ArrayList<>();
        List<Runnable> actions = new ArrayList<>();
        if (!Traffic.running && !domain.endsWith(".onion")) {
            labels.add(getString(R.string.exit_country));
            actions.add(() -> chooseExitCountry(domain, domain, false));
        }
        if (torReady()) {
            labels.add(getString(R.string.new_exit));
            actions.add(() -> rotateExit(domain, false));
        }
        labels.add(getString(R.string.copy_launch_browser));
        actions.add(() -> openSiteInTorBrowser(domain));
        if (!Traffic.running) {
            labels.add(getString(R.string.delete_rule));
            actions.add(() -> {
                if (locked()) return;
                TreeSet<String> copy = rules.domains();
                copy.remove(domain);
                rules.setDomains(copy);
                buildSites();
                updateConfigSummary();
                sync();
            });
        }
        new AlertDialog.Builder(this).setTitle(domain).setItems(labels.toArray(new String[0]),
                (dialog, position) -> actions.get(position).run()).setNegativeButton(getString(R.string.close), null).show();
    }

    private void addDomain() {
        if (locked()) return;
        EditText edit = input("example.org");
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        edit.setSingleLine(true);
        LinearLayout container = column();
        container.setPadding(dp(22), dp(8), dp(22), 0);
        container.addView(edit, match());
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(getString(R.string.add_site)).setView(container)
                .setPositiveButton(getString(R.string.add), null).setNegativeButton(getString(R.string.cancel), null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (locked()) return;
            String host = Rules.parseDomain(edit.getText().toString());
            if (host == null) {
                edit.setError(getString(R.string.domain_hint));
                return;
            }
            TreeSet<String> domains = rules.domains();
            domains.add(host);
            rules.setDomains(domains);
            dialog.dismiss();
            buildSites();
            updateConfigSummary();
            sync();
        });
    }

    private void buildTraffic() {
        latencyLabels.clear();
        int position = scroll.getScrollY();
        body.removeAllViews();
        body.addView(text(getString(R.string.routes_help), 14, MUTED, false),
                margins(0, 6, 11));
        List<Traffic.Entry> latest = Traffic.latest();
        if (latest.isEmpty()) body.addView(empty(getString(R.string.routes_empty)));
        for (int i = 0; i < Math.min(latest.size(), 70); i++) {
            Traffic.Entry entry = latest.get(i);
            LinearLayout row = panelRow();
            LinearLayout details = column();
            details.addView(text(entry.host, 15, TEXT, true));
            details.addView(text(entry.owner.equals("unknown") ? getString(R.string.route_unknown_app) : entry.app, 12, MUTED, false));
            row.addView(details, weighted());
            LinearLayout badge = column();
            TextView label = chip(routeText(entry), entry.tor ? BORDER : BACK, entry.tor ? LAVENDER : MUTED);
            label.setGravity(Gravity.END);
            label.setMaxWidth(dp(147));
            badge.addView(label);
            if (entry.exitIp != null) {
                TextView ip = text(entry.exitIp, 11, MUTED, false);
                ip.setTypeface(Typeface.MONOSPACE);
                ip.setGravity(Gravity.END);
                badge.addView(ip);
            }
            badge.setPadding(dp(8), 0, 0, 0);
            row.addView(badge);
            body.addView(row, margins(0, 0, 6));
        }
        scroll.post(() -> scroll.scrollTo(0, position));
    }

    private String routeText(Traffic.Entry entry) {
        if (!entry.tor) return getString(R.string.direct);
        if (entry.country != null) {
            return new Locale("", entry.country).getDisplayCountry(AppLanguage.locale(this)) + " · " + entry.country;
        }
        return entry.message == null ? getString(R.string.unknown_country) : UiMessages.display(this, entry.message);
    }

    private void addLatency(LinearLayout lines, String target) {
        TextView label = text("TCP –", 12, MUTED, false);
        latencyLabels.put(target, label);
        lines.addView(label);
    }

    private String latencyText(List<Traffic.Latency> latencies, String target, boolean app) {
        for (Traffic.Latency sample : latencies) {
            if (app ? Rules.ownsApp(sample.owner, target) : Rules.matchesDomain(target, sample.host)) {
                return getString(R.string.tcp_latency, sample.millis);
            }
        }
        return "TCP –";
    }

    private void sync() {
        String current = Traffic.status;
        boolean running = Traffic.running;
        boolean ready = running && Traffic.capturing && current.startsWith("Tor подключён");
        if (running) connectionPreviewUntil = 0;
        homeBackdrop.setConnectionState(running || SystemClock.uptimeMillis() < connectionPreviewUntil, ready);
        String badge = ready ? getString(R.string.tor_online) : running ? getString(R.string.tor_connecting) : getString(R.string.vpn_off);
        if (!badge.contentEquals(statusTag.getText())) {
            statusTag.setText(badge);
            statusTag.setTextColor(ready ? CONNECTED : TEXT);
        }
        int details = current.indexOf(" · ");
        String detail = ready ? details < 0 ? "" : current.substring(details + 3) : current;
        if ("Отключено".equals(detail)) detail = "";
        setText(status, UiMessages.display(this, detail));
        String primaryLabel = running ? getString(R.string.vpn_disconnect) : getString(R.string.connect_tor);
        if (!TextUtils.equals(primaryLabel, action.getContentDescription()) || wasReady != ready) {
            action.setContentDescription(primaryLabel);
            int foreground = ready ? CONNECTED : running ? TEXT : INK;
            action.setImageDrawable(new RouteGlyph(RouteGlyph.POWER, foreground, powerGlyphSize));
            action.setBackground(new RippleDrawable(ColorStateList.valueOf(0x4BEBD9FF),
                    oval(running ? 0xEB352060 : LAVENDER, ready ? CONNECTED : running ? 0xFF9671DF : LAVENDER),
                    oval(Color.WHITE, Color.TRANSPARENT)));
        }
        int revision = Traffic.revision();
        if (shownTraffic != revision || wasRunning != running || wasReady != ready) {
            shownTraffic = revision;
            wasRunning = running;
            wasReady = ready;
            if (tab == RULES && siteRules) buildSites();
            if (showingApps()) populateApps();
            if (tab == ROUTES) buildTraffic();
        }
        if (!latencyLabels.isEmpty()) {
            List<Traffic.Latency> latencies = ready ? Traffic.latestLatencies() : Collections.emptyList();
            latencyLabels.forEach((target, label) -> setText(label, latencyText(latencies, target, false)));
        }
        updateAppLatencies();
    }

    private void updateConfigSummary() {
        if (caption == null) return;
        int appCount = rules.appModes(installedBrowsers).size();
        int domainsCount = rules.domains().size();
        setText(caption, getString(R.string.app_count, appCount, domainsCount));
    }

    private static void setText(TextView view, String text) {
        if (!text.contentEquals(view.getText())) view.setText(text);
    }

    private void toggle() {
        if (Traffic.running) {
            startService(new Intent(this, RouteVpn.class).setAction(RouteVpn.STOP));
            return;
        }
        if (!rules.hasRouteSettings()) {
            toast(getString(R.string.choose_a_rule));
            showRuleList(false);
            return;
        }
        Intent permission = VpnService.prepare(this);
        if (permission != null) {
            showConnectionPreview();
            startActivityForResult(permission, VPN_REQUEST);
        } else {
            startVpn();
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK) {
            if (requestCode == VPN_REQUEST) {
                connectionPreviewUntil = 0;
                sync();
            }
            return;
        }
        if (requestCode == VPN_REQUEST) {
            startVpn();
        } else if (data != null && data.getData() != null) {
            if (requestCode == EXPORT_SETTINGS) exportSettings(data.getData());
            if (requestCode == IMPORT_SETTINGS) importSettings(data.getData());
        }
    }

    private void openBackupPicker(boolean save) {
        if (!save && locked()) return;
        Intent picker = new Intent(save ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json");
        if (save) {
            picker.putExtra(Intent.EXTRA_TITLE, "Veil-settings.json");
        } else {
            picker.setType("*/*");
            picker.putExtra(Intent.EXTRA_MIME_TYPES,
                    new String[]{"application/json", "text/plain", "application/octet-stream"});
        }
        try {
            startActivityForResult(picker, save ? EXPORT_SETTINGS : IMPORT_SETTINGS);
        } catch (android.content.ActivityNotFoundException e) {
            toast(getString(R.string.no_file_app));
        }
    }

    private void exportSettings(Uri file) {
        new Thread(() -> {
            try {
                byte[] snapshot = rules.snapshot().encode();
                try (OutputStream output = getContentResolver().openOutputStream(file, "wt")) {
                    if (output == null) throw new IOException("Не удалось открыть файл");
                    output.write(snapshot);
                }
            } catch (Exception e) {
                runOnUiThread(() -> toast(getString(R.string.backup_failed)));
                return;
            }
            runOnUiThread(() -> toast(getString(R.string.backup_saved)));
        }, "routes-export").start();
    }

    private void importSettings(Uri file) {
        if (locked()) return;
        new Thread(() -> {
            try (InputStream input = getContentResolver().openInputStream(file)) {
                if (input == null) throw new IOException("Файл недоступен");
                SettingsBackup backup = SettingsBackup.read(input);
                runOnUiThread(() -> confirmImport(backup));
            } catch (Exception e) {
                runOnUiThread(() -> toast(getString(R.string.backup_read_failed)));
            }
        }, "routes-import").start();
    }

    private void confirmImport(SettingsBackup backup) {
        if (isFinishing() || isDestroyed() || locked()) return;
        new AlertDialog.Builder(this).setTitle(getString(R.string.restore_settings))
                .setMessage(getString(R.string.restore_confirm, backup.apps.size(), backup.sites.size()))
                .setNegativeButton(getString(R.string.cancel), null)
                .setPositiveButton(getString(R.string.import_action), (dialog, which) -> {
                    if (locked()) return;
                    new Thread(() -> {
                        try {
                            rules.restore(backup);
                        } catch (org.json.JSONException e) {
                            runOnUiThread(() -> toast(getString(R.string.restore_failed)));
                            return;
                        }
                        runOnUiThread(() -> {
                            if (isFinishing() || isDestroyed()) return;
                            updateConfigSummary();
                            showTab(tab);
                            toast(getString(R.string.restore_done));
                        });
                    }, "routes-restore").start();
                }).show();
    }

    private void showConnectionPreview() {
        connectionPreviewUntil = SystemClock.uptimeMillis() + 1_500;
        homeBackdrop.setConnectionState(true, false);
    }

    private void startVpn() {
        showConnectionPreview();
        startForegroundService(new Intent(this, RouteVpn.class).setAction(RouteVpn.START));
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !getPreferences(MODE_PRIVATE).getBoolean("asked_notifications", false)) {
            getPreferences(MODE_PRIVATE).edit().putBoolean("asked_notifications", true).apply();
            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 8);
        }
    }

    private boolean locked() {
        if (!Traffic.running) return false;
        toast(getString(R.string.rules_locked));
        return true;
    }

    private void settings() {
        settings(null);
    }

    private void buildSettingsPage() {
        settingsSection(getString(R.string.interface_section));
        String language = AppLanguage.labels(this)[AppLanguage.selection(this)];
        settingsRow(getString(R.string.app_language), text(language, 13, MUTED, false), this::chooseLanguage);

        settingsSection(getString(R.string.connection));
        bridgeDescription = text(bridgeSummary(), 13, MUTED, false);
        settingsRow(getString(R.string.bridges_and_method), bridgeDescription, this::settings);

        settingsSection(getString(R.string.diagnostics));
        settingsRow(getString(R.string.check_connection), null, () -> ConnectionCheck.show(this));
        settingsRow(getString(R.string.logs), null, () -> Diagnostics.show(this));

        settingsSection(getString(R.string.rules_and_shortcuts));
        settingsRow(getString(R.string.save_backup), null, () -> openBackupPicker(true));
        settingsRow(getString(R.string.load_backup), null, () -> openBackupPicker(false));
        settingsRow(getString(R.string.add_quick_tile), null, this::addQuickTile);
        settingsRow(getString(R.string.open_tor_browser), null, () -> openTorBrowser(true));

        settingsSection(getString(R.string.follow_news));
        settingsRow(getString(R.string.telegram_channel), text("@GimmieFiljy", 13, MUTED, false),
                () -> openLink("https://t.me/GimmieFiljy"));
        settingsRow(getString(R.string.author_socials), text("Gi2Link", 13, MUTED, false),
                () -> openLink("https://gi2mie.github.io/Gi2Link"));
    }

    private void chooseLanguage() {
        new AlertDialog.Builder(this).setTitle(R.string.app_language)
                .setSingleChoiceItems(AppLanguage.labels(this), AppLanguage.selection(this), (dialog, selected) -> {
                    dialog.dismiss();
                    AppLanguage.select(this, selected);
                })
                .setNegativeButton(R.string.cancel, null).show();
    }

    private void openLink(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            toast(getString(R.string.no_link_handler));
        }
    }

    private void settingsSection(String title) {
        TextView heading = text(title, 13, LAVENDER, true);
        heading.setAccessibilityHeading(true);
        body.addView(heading, margins(0, 18, 6));
    }

    private void settingsRow(String title, TextView detail, Runnable open) {
        LinearLayout item = row();
        item.setMinimumHeight(dp(52));
        item.setPadding(0, dp(8), 0, dp(8));
        LinearLayout labels = column();
        labels.addView(text(title, 16, TEXT, true));
        if (detail != null) labels.addView(detail, margins(0, 2, 0));
        item.addView(labels, weighted());
        ImageView chevron = new ImageView(this);
        chevron.setImageDrawable(new RouteGlyph(RouteGlyph.CHEVRON, MUTED, dp(20)));
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        item.addView(chevron, new LinearLayout.LayoutParams(dp(25), dp(25)));
        item.setBackground(ripple(Color.TRANSPARENT, 8));
        item.setOnClickListener(view -> open.run());
        item.setFocusable(true);
        body.addView(item, match());
        body.addView(divider(), new LinearLayout.LayoutParams(-1, dp(1)));
    }

    private String bridgeSummary() {
        Rules.BridgeSettings saved = rules.bridgeSettings();
        if (saved.mode == BridgeProfile.CUSTOM) {
            return saved.active == Rules.BACKUP_BRIDGES ? getString(R.string.my_backup_bridges) : getString(R.string.my_primary_bridges);
        }
        return getString(BridgeProfile.LABELS[saved.mode]);
    }

    private void settings(String importedBridges) {
        LinearLayout container = column();
        container.setPadding(dp(16), dp(12), dp(16), dp(4));
        LinearLayout connection = panel();
        connection.addView(text(getString(R.string.tor_connection), 17, TEXT, true));
        container.addView(connection, margins(0, 0, 10));
        RadioGroup methods = new RadioGroup(this);
        int[] buttonIds = new int[BridgeProfile.LABELS.length];
        for (int i = 0; i < buttonIds.length; i++) {
            RadioButton button = new RadioButton(this);
            buttonIds[i] = View.generateViewId();
            button.setId(buttonIds[i]);
            button.setText(BridgeProfile.LABELS[i]);
            button.setMinHeight(dp(44));
            methods.addView(button);
        }
        Rules.BridgeSettings savedBridges = rules.bridgeSettings();
        int[] selection = {importedBridges == null ? savedBridges.mode : BridgeProfile.CUSTOM};
        methods.check(buttonIds[selection[0]]);
        connection.addView(methods, margins(0, 4, 8));

        LinearLayout manual = column();
        manual.addView(text(getString(R.string.bridge_profile), 15, TEXT, true));
        String[] profileNames = {getString(R.string.primary), getString(R.string.backup)};
        int[] profileSelection = {savedBridges.active};
        int[] profileIds = new int[profileNames.length];
        String[] savedLists = {savedBridges.primary, savedBridges.backup};
        String[] drafts = savedLists.clone();
        if (importedBridges != null) drafts[profileSelection[0]] = importedBridges;
        RadioGroup profiles = new RadioGroup(this);
        profiles.setOrientation(RadioGroup.HORIZONTAL);
        for (int index = 0; index < profileNames.length; index++) {
            RadioButton profile = new RadioButton(this);
            profileIds[index] = View.generateViewId();
            profile.setId(profileIds[index]);
            profile.setText(profileNames[index]);
            profile.setMinHeight(dp(48));
            profiles.addView(profile, new RadioGroup.LayoutParams(0, -2, 1));
        }
        profiles.check(profileIds[profileSelection[0]]);
        manual.addView(profiles, match());
        TextView bridgeLastSuccess = text("", 13, MUTED, false);
        manual.addView(bridgeLastSuccess, margins(0, 0, 8));
        Runnable showBridgeHistory = () -> {
            long time = rules.lastBridgeSuccess(profileSelection[0]);
            if (time == 0) {
                bridgeLastSuccess.setText(getString(R.string.no_bridge_success));
            } else {
                String date = android.text.format.DateUtils.formatDateTime(this, time,
                        android.text.format.DateUtils.FORMAT_SHOW_DATE |
                                android.text.format.DateUtils.FORMAT_SHOW_TIME);
                bridgeLastSuccess.setText(getString(R.string.last_connection, date));
            }
        };
        showBridgeHistory.run();
        manual.addView(text(getString(R.string.bridge_manual_help), 13, MUTED, false));
        EditText bridges = input(getString(R.string.bridge_lines));
        bridges.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE |
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        bridges.setMaxLines(5);
        bridges.setMinLines(2);
        bridges.setText(drafts[profileSelection[0]]);
        profiles.setOnCheckedChangeListener((group, checked) -> {
            drafts[profileSelection[0]] = bridges.getText().toString();
            profileSelection[0] = checked == profileIds[Rules.BACKUP_BRIDGES] ? Rules.BACKUP_BRIDGES : Rules.PRIMARY_BRIDGES;
            bridges.setError(null);
            bridges.setText(drafts[profileSelection[0]]);
            showBridgeHistory.run();
        });
        manual.addView(bridges, margins(0, 8, 8));
        manual.setVisibility(selection[0] == BridgeProfile.CUSTOM ? View.VISIBLE : View.GONE);
        connection.addView(manual, match());
        LinearLayout bridgeActions = row();
        TextView getBridges = button(getString(R.string.get_bridges), BORDER, LAVENDER);
        getBridges.setOnClickListener(v -> bridgeSources());
        LinearLayout.LayoutParams getBridgesParams = weighted();
        getBridgesParams.rightMargin = dp(5);
        bridgeActions.addView(getBridges, getBridgesParams);
        TextView paste = button(getString(R.string.paste_clipboard), BORDER, LAVENDER);
        paste.setOnClickListener(v -> {
            try {
                ClipboardManager clipboard = getSystemService(ClipboardManager.class);
                ClipData clip = clipboard == null ? null : clipboard.getPrimaryClip();
                CharSequence text = clip != null && clip.getItemCount() > 0
                        ? clip.getItemAt(0).getText() : null;
                String value = BridgeProfile.importText(text);
                methods.check(buttonIds[BridgeProfile.CUSTOM]);
                bridges.setText(value);
            } catch (IllegalArgumentException e) {
                toast(UiMessages.display(this, e.getMessage()));
            } catch (RuntimeException e) {
                toast(getString(R.string.clipboard_read_failed));
            }
        });
        bridgeActions.addView(paste, weighted());
        connection.addView(bridgeActions, margins(0, 3, 10));

        TextView externalHelp = text(getString(R.string.orbot_help),
                13, MUTED, false);
        connection.addView(externalHelp, margins(0, 0, 4));
        Runnable showMethodOptions = () -> {
            boolean external = selection[0] == BridgeProfile.ORBOT;
            manual.setVisibility(selection[0] == BridgeProfile.CUSTOM ? View.VISIBLE : View.GONE);
            bridgeActions.setVisibility(external ? View.GONE : View.VISIBLE);
            externalHelp.setVisibility(external ? View.VISIBLE : View.GONE);
        };
        showMethodOptions.run();
        methods.setOnCheckedChangeListener((group, checked) -> {
            for (int i = 0; i < buttonIds.length; i++) {
                if (buttonIds[i] == checked) selection[0] = i;
            }
            showMethodOptions.run();
        });
        ScrollView settingsScroll = new ScrollView(this);
        settingsScroll.addView(container);
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(getString(R.string.bridges_and_method)).setView(settingsScroll)
                .setPositiveButton(getString(R.string.save), null)
                .setNegativeButton(getString(R.string.cancel), null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            drafts[profileSelection[0]] = bridges.getText().toString();
            String[] lists = drafts.clone();
            for (int index = 0; index < lists.length; index++) {
                boolean required = selection[0] == BridgeProfile.CUSTOM && index == profileSelection[0];
                if (!required && savedLists[index].equals(lists[index])) continue;
                try {
                    lists[index] = String.join("\n", required ? BridgeProfile.custom(lists[index]).lines
                            : BridgeProfile.parse(lists[index]));
                } catch (IllegalArgumentException e) {
                    methods.check(buttonIds[BridgeProfile.CUSTOM]);
                    profiles.check(profileIds[index]);
                    bridges.setError(UiMessages.display(this, e.getMessage()));
                    bridges.requestFocus();
                    return;
                }
            }
            Rules.BridgeSettings updated = new Rules.BridgeSettings(selection[0], profileSelection[0],
                    lists[Rules.PRIMARY_BRIDGES], lists[Rules.BACKUP_BRIDGES]);
            rules.setBridgeSettings(updated, rules.autoBrowser());
            if (bridgeDescription != null) bridgeDescription.setText(bridgeSummary());
            dialog.dismiss();
            boolean changed = updated.mode != savedBridges.mode || updated.mode == BridgeProfile.CUSTOM &&
                    (updated.active != savedBridges.active || !updated.activeBridges().equals(savedBridges.activeBridges()));
            if (changed && Traffic.running) {
                if (Traffic.canReconnect) startService(new Intent(this, RouteVpn.class).setAction(RouteVpn.RECONNECT));
                else toast(getString(R.string.restart_to_apply));
            }
        });
    }

    private void receiveBridgeText(Intent intent) {
        try {
            settings(BridgeProfile.importText(intent.getCharSequenceExtra(Intent.EXTRA_TEXT)));
        } catch (IllegalArgumentException e) {
            toast(UiMessages.display(this, e.getMessage()));
        } catch (RuntimeException e) {
            toast(getString(R.string.shared_text_failed));
        } finally {
            intent.setAction(null);
            intent.removeExtra(Intent.EXTRA_TEXT);
        }
    }

    private void bridgeSources() {
        String[] sources = {"Telegram · @GetBridgesBot", getString(R.string.mail_bridge_source), getString(R.string.web_bridge_source)};
        new AlertDialog.Builder(this).setTitle(getString(R.string.get_bridges))
                .setItems(sources, (dialog, source) -> {
                    Intent intent;
                    if (source == 0) {
                        toast(getString(R.string.bridge_bot_hint));
                        intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://t.me/GetBridgesBot"));
                    } else if (source == 1) {
                        toast(getString(R.string.bridge_mail_hint));
                        intent = new Intent(Intent.ACTION_SENDTO, Uri.parse("mailto:bridges@torproject.org"));
                    } else {
                        intent = new Intent(Intent.ACTION_VIEW, Uri.parse("https://bridges.torproject.org/options"));
                    }
                    try {
                        startActivity(intent);
                    } catch (ActivityNotFoundException e) {
                        toast(source == 1 ? getString(R.string.bridge_mail_unavailable)
                                : getString(R.string.no_link_handler));
                    }
                })
                .setNegativeButton(getString(R.string.cancel), null).show();
    }

    private void addQuickTile() {
        if (Build.VERSION.SDK_INT >= 33) {
            StatusBarManager manager = getSystemService(StatusBarManager.class);
            manager.requestAddTileService(VpnTile.component(this), getText(R.string.veil_vpn), VpnTile.icon(this),
                    getMainExecutor(), result -> {
                        if (result == StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED) {
                            toast(getString(R.string.tile_exists));
                        } else if (result != StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED
                                && result != StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED) {
                            toast(getString(R.string.tile_manual));
                        }
                    });
        } else {
            toast(getString(R.string.tile_manual));
        }
    }

    private Intent torBrowserLauncher() {
        Intent launch = getPackageManager().getLaunchIntentForPackage(BROWSER);
        return launch != null ? launch : getPackageManager().getLaunchIntentForPackage(BROWSER_ALPHA);
    }

    private void openTorBrowser(boolean showMissing) {
        Intent launch = torBrowserLauncher();
        if (launch != null) startActivity(launch);
        else if (showMissing) toast(getString(R.string.browser_missing));
    }

    private void openSiteInTorBrowser(String domain) {
        Intent launch = torBrowserLauncher();
        if (launch == null) {
            toast(getString(R.string.browser_missing));
            return;
        }
        ClipboardManager clipboard = getSystemService(ClipboardManager.class);
        if (clipboard == null) {
            toast(getString(R.string.clipboard_unavailable));
            return;
        }
        String scheme = domain.endsWith(".onion") ? "http" : "https";
        Uri url = new Uri.Builder().scheme(scheme).authority(domain).path("/").build();
        clipboard.setPrimaryClip(ClipData.newPlainText("Tor Browser", url.toString()));
        startActivity(launch);
    }

    private void toast(String text) {
        Toast.makeText(this, text, Toast.LENGTH_LONG).show();
    }

    private TextView empty(String label) {
        TextView view = text(label, 14, MUTED, false);
        view.setPadding(dp(14), dp(13), dp(14), dp(13));
        view.setBackground(shape(CARD, 14));
        return view;
    }

    private String modeName(int mode) {
        if (mode == Rules.ALL) return getString(R.string.through_tor);
        if (mode == Rules.DOMAINS) return getString(R.string.by_site);
        return getString(R.string.direct);
    }

    private LinearLayout panel() {
        LinearLayout panel = column();
        panel.setBackground(surface(CARD, 18));
        panel.setPadding(dp(14), dp(12), dp(14), dp(12));
        return panel;
    }

    private LinearLayout panelRow() {
        LinearLayout row = row();
        row.setPadding(0, dp(9), 0, dp(9));
        row.setMinimumHeight(dp(62));
        return row;
    }

    private View divider() {
        View view = new View(this);
        view.setBackgroundColor(BORDER);
        view.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return view;
    }

    private GradientDrawable oval(int fill, int stroke) {
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.OVAL);
        background.setColor(fill);
        if (stroke != Color.TRANSPARENT) background.setStroke(dp(1), stroke);
        return background;
    }

    private LinearLayout row() {
        LinearLayout row = new LinearLayout(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        return row;
    }

    private LinearLayout column() {
        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        return column;
    }

    private TextView text(String value, int size, int color, boolean bold) {
        TextView text = new TextView(this);
        text.setText(value);
        text.setTextSize(size);
        text.setTextColor(color);
        if (bold) text.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        return text;
    }

    private TextView chip(String value, int fill, int color) {
        TextView chip = text(value, 12, color, true);
        chip.setPadding(dp(10), dp(7), dp(10), dp(7));
        chip.setBackground(shape(fill, 11));
        return chip;
    }

    private TextView button(String value, int fill, int color) {
        Button button = new Button(this);
        button.setText(value);
        button.setTextSize(13);
        button.setTextColor(color);
        button.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        button.setAllCaps(false);
        button.setLetterSpacing(0.01f);
        button.setMinWidth(0);
        button.setMinimumWidth(0);
        button.setMinHeight(dp(48));
        button.setGravity(Gravity.CENTER);
        button.setPadding(dp(10), dp(8), dp(10), dp(8));
        button.setStateListAnimator(null);
        button.setBackgroundTintList(null);
        button.setBackground(ripple(fill, 14));
        return button;
    }

    private EditText input(String hint) {
        EditText edit = new EditText(this);
        edit.setTextSize(15);
        edit.setTextColor(TEXT);
        edit.setHintTextColor(MUTED);
        edit.setHint(hint);
        edit.setPadding(dp(12), dp(9), dp(12), dp(9));
        edit.setBackground(surface(CARD, 14));
        return edit;
    }

    private GradientDrawable shape(int color, int radius) {
        GradientDrawable background = new GradientDrawable();
        background.setColor(color);
        background.setCornerRadius(dp(radius));
        return background;
    }

    private GradientDrawable surface(int color, int radius) {
        GradientDrawable background = shape(color, radius);
        background.setStroke(dp(1), BORDER);
        return background;
    }

    private RippleDrawable ripple(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(0x30E8D9FF), shape(color, radius),
                shape(Color.WHITE, radius));
    }

    private LinearLayout.LayoutParams weighted() {
        return new LinearLayout.LayoutParams(0, -2, 1);
    }

    private LinearLayout.LayoutParams match() {
        return new LinearLayout.LayoutParams(-1, -2);
    }

    private LinearLayout.LayoutParams margins(int left, int top, int bottom) {
        LinearLayout.LayoutParams params = match();
        params.setMargins(dp(left), dp(top), 0, dp(bottom));
        return params;
    }

    private int dp(int value) {
        return Math.round(value * getResources().getDisplayMetrics().density);
    }
}
