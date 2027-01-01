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
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.InsetDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.text.Editable;
import android.text.InputType;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.text.format.DateUtils;
import android.text.style.TypefaceSpan;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.CheckBox;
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
import android.widget.Space;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.IDN;
import java.util.function.Consumer;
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
    private static final int HOME = 0;
    private static final int RULES = 1;
    private static final int ROUTES = 2;
    private static final int SETTINGS = 3;
    private static final int[] TABS = {R.string.home, R.string.rules, R.string.routes, R.string.settings};
    private static final int[] SWIPE_TABS = {HOME, RULES, RULES, ROUTES, SETTINGS};
    private static final int SWIPE_SITES = RULES + 1;
    private static final int[] TAB_ICONS = {RouteGlyph.HOME, RouteGlyph.RULES, RouteGlyph.ROUTES, RouteGlyph.SETTINGS};
    private static final String BROWSER = Rules.TOR_BROWSER;
    private static final String BROWSER_ALPHA = "org.torproject.torbrowser_alpha";
    private static final int VPN_REQUEST = 7;
    private static final int EXPORT_SETTINGS = 12;
    private static final int IMPORT_SETTINGS = 13;
    private byte[] pendingExport;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, TextView> latencyLabels = new HashMap<>();
    private Rules rules;
    private VeilTheme theme;
    private LinearLayout root;
    private Drawable sectionBackground;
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
    private VeilHomeArt homeBackdrop;
    private VeilHomeArt.Logo homeLogo;
    private HomeRouteDiagram homeRouteDiagram;
    private ConnectProgress progress;
    private VeilSheet nodeSheet;
    private Runnable refreshNode;
    private TextView batchButton;
    private ImageButton aboutButton;
    private LinearLayout settingsCard;
    private LinearLayout updateBanner;
    private TextView downloadButton, updateDetail;
    private ReleaseCheck update;
    private String installedNotes = "";
    private long nextReleaseCheck;
    private boolean checkingRelease;
    private final List<Consumer<String>> releaseCallbacks = new ArrayList<>();
    private boolean resumed;
    private static final int ALLOW_INSTALL = 14;
    private ScrollView scroll;
    private ImageView headerLogo;
    private TextView sectionTitle;
    private TextView tagline;
    private TextView status;
    private TextView statusTag;
    private Button action;
    private LinearLayout quickActions;
    private TextView retry;
    private TextView applyHome;
    private TextView bridgeDescription;
    private LinearLayout pendingBar;
    private TextView applyChanges;
    private boolean pendingRules;
    private int tab;
    private boolean siteRules;
    private int shownTraffic = -1;
    private boolean wasRunning;
    private boolean wasCapturing;
    private boolean wasReady;
    private long connectionPreviewUntil;
    private String filter = "";
    private String siteFilter = "";
    private static final int SITE_PAGE = 24;
    private int visibleSites = SITE_PAGE;
    private String routeFilter = "";
    private int routeMode;
    private LinearLayout routesPage;
    private LinearLayout routeTools, routeModes;
    private TextView usageLine;
    private SessionUsage.Snapshot previousUsage;
    private VeilSheet usageSheet;
    private final Map<String, TextView> siteConnections = new HashMap<>();
    private Set<String> listedDirect = Collections.emptySet();
    private Set<String> listedDomains = Collections.emptySet();
    private List<InstalledApp> installedApps;
    private Set<String> installedBrowsers = Collections.emptySet();
    private boolean loadingApps;
    private final Runnable refreshAppRows = this::refreshAppRows;
    private final Runnable vpnStateChanged = this::sync;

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
            handler.postDelayed(this, Traffic.powerSaving ? 2_000 : 750);
        }
    };

    @Override protected void attachBaseContext(Context context) {
        super.attachBaseContext(AppLanguage.wrap(context));
    }

    @Override public void onCreate(Bundle state) {
        theme = VeilTheme.read(this);
        setTheme(theme.light ? R.style.AppThemeLight : R.style.AppTheme);
        super.onCreate(state);
        rules = new Rules(this);
        rules.loadModes();
        VeilWidget.refresh(this);
        Object retained = getLastNonConfigurationInstance();
        if (retained instanceof byte[]) pendingExport = (byte[]) retained;
        if (state != null) {
            tab = state.getInt("section", HOME);
            siteRules = state.getBoolean("siteRules");
            filter = state.getString("appFilter", "");
            siteFilter = state.getString("siteFilter", "");
            routeMode = state.getInt("routeMode", 0);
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
        resumed = true;
        if (VeilTheme.read(this).light != theme.light) {
            recreate();
            return;
        }
        setHomeMotion(!Traffic.powerSaving);
        Traffic.addVpnListener(vpnStateChanged);
        refreshInstalledApps();
        if (tab == RULES && siteRules) buildSites();
        updateConfigSummary();
        handler.removeCallbacks(refresh);
        handler.post(refresh);
    }

    @Override protected void onPause() {
        resumed = false;
        super.onPause();
        VeilWidget.refresh(this);
        swipeStage.finishMotion();
        handler.removeCallbacks(refreshAppRows);
        Traffic.removeVpnListener(vpnStateChanged);
        setHomeMotion(false);
        if (usageSheet != null) usageSheet.dismiss();
        previousUsage = null;
        handler.removeCallbacks(refresh);
    }

    private void setHomeMotion(boolean enabled) {
        homeBackdrop.setResumed(enabled);
        homeLogo.setResumed(enabled);
        homeRouteDiagram.setResumed(enabled);
    }

    @Override protected void onSaveInstanceState(Bundle output) {
        output.putInt("section", tab);
        output.putBoolean("siteRules", siteRules);
        output.putString("appFilter", filter);
        output.putString("siteFilter", siteFilter);
        output.putInt("routeMode", routeMode);
        super.onSaveInstanceState(output);
    }

    private void build() {
        FrameLayout window = new FrameLayout(this);
        homeBackdrop = new VeilHomeArt(this, theme.light);
        window.addView(homeBackdrop, new FrameLayout.LayoutParams(-1, -1));
        root = column();
        sectionBackground = new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM,
                new int[]{theme.background, theme.bottom});
        root.setFocusableInTouchMode(true);
        window.addView(root, new FrameLayout.LayoutParams(-1, -1));
        setContentView(window);

        LinearLayout header = column();
        header.setPadding(dp(20), dp(12), dp(20), dp(15));
        LinearLayout titleRow = row();
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        headerLogo = new ImageView(this);
        headerLogo.setImageDrawable(new VeilMark(this, theme.light));
        headerLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        headerLogo.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        int logoSize = dp(38);
        int logoGap = dp(8);
        LinearLayout.LayoutParams logoLayout = new LinearLayout.LayoutParams(logoSize, logoSize);
        logoLayout.setMarginEnd(logoGap);
        titleRow.addView(headerLogo, logoLayout);
        sectionTitle = text(getString(R.string.veil_name), 36, theme.text, true);
        sectionTitle.setLetterSpacing(-0.03f);
        sectionTitle.setAccessibilityHeading(true);
        titleRow.addView(sectionTitle, weighted());
        batchButton = button(getString(R.string.bulk_select), theme.tint, theme.accent);
        buttonIcon(batchButton, RouteGlyph.SELECT_MANY, theme.accent);
        batchButton.setOnClickListener(v -> bulkRules());
        titleRow.addView(batchButton);
        aboutButton = ruleIconAction(RouteGlyph.INFO, getString(R.string.about_veil), this::about);
        titleRow.addView(aboutButton);
        header.addView(titleRow, match());
        tagline = text(getString(R.string.veil_tagline), 14, theme.muted, false);
        header.addView(tagline, margins(0, 11, 0));
        root.addView(header, match());

        ruleNav = column();
        ruleNav.setPadding(dp(20), dp(2), dp(20), dp(10));
        root.addView(ruleNav, match());

        swipeStage = new TabSwipeFrame(this,
                step -> swipePosition() + step >= 0 && swipePosition() + step < SWIPE_TABS.length,
                this::swipeToAdjacentPage,
                () -> tab == HOME ? home : showingApps() ? appsPage : tab == ROUTES ? routesPage : scroll,
                page -> page == home || page == appsPage || page == routesPage);
        root.addView(swipeStage, new LinearLayout.LayoutParams(-1, 0, 1));
        home = connectionHome();
        swipeStage.addView(home, new FrameLayout.LayoutParams(-1, -1));

        scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setPadding(dp(20), 0, dp(20), dp(14));
        body = column();
        scroll.addView(body, new ScrollView.LayoutParams(-1, -2));
        swipeStage.addView(scroll, new FrameLayout.LayoutParams(-1, -1));
        buildApps();
        swipeStage.addView(appsPage, new FrameLayout.LayoutParams(-1, -1));
        buildRoutesPage();
        swipeStage.addView(routesPage, new FrameLayout.LayoutParams(-1, -1));

        tabBar = row();
        tabBar.setPadding(dp(3), dp(3), dp(3), dp(3));
        tabBar.setBackground(surface(theme.card, 20));
        LinearLayout.LayoutParams navigation = match();
        navigation.setMargins(dp(12), dp(3), dp(12), dp(4));
        root.addView(tabBar, navigation);
        root.requestFocus();
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        if (swipeStage != null && swipeStage.handleSwipe(event, canceled -> super.dispatchTouchEvent(canceled))) {
            return true;
        }
        return super.dispatchTouchEvent(event);
    }

    private View connectionHome() {
        ScrollView viewport = new ScrollView(this);
        viewport.setFillViewport(true);
        viewport.setHorizontalScrollBarEnabled(false);
        viewport.setVerticalScrollBarEnabled(false);
        LinearLayout center = column();
        center.setGravity(Gravity.CENTER_HORIZONTAL);
        center.setPadding(dp(12), dp(4), dp(12), dp(14));
        viewport.addView(center, new ScrollView.LayoutParams(-1, -2));

        Configuration configuration = getResources().getConfiguration();
        boolean landscape = configuration.orientation == Configuration.ORIENTATION_LANDSCAPE;
        int logoWidth = Math.min(configuration.screenWidthDp - 24, landscape ? 245 : 440);
        addHomeSpace(center, .24f);
        homeLogo = new VeilHomeArt.Logo(this, theme.light);
        center.addView(homeLogo, new LinearLayout.LayoutParams(dp(logoWidth), dp(Math.round(logoWidth * .84f))));
        addHomeSpace(center, .26f);

        statusTag = text("", 29, theme.light ? 0xFF1A0939 : 0xFFE3C7FD, true);
        statusTag.setGravity(Gravity.CENTER);
        statusTag.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        center.addView(statusTag, match());
        status = text("", 15, theme.light ? 0xFF37215F : 0xFFD3C0E9, false);
        status.setGravity(Gravity.CENTER);
        status.setMinimumHeight(dp(21));
        status.setMaxWidth(dp(340));
        status.setMaxLines(2);
        status.setEllipsize(TextUtils.TruncateAt.END);
        FrameLayout detailSlot = new FrameLayout(this);
        detailSlot.setMinimumHeight(dp(35));
        detailSlot.addView(status, new FrameLayout.LayoutParams(-1, -2, Gravity.CENTER));
        progress = new ConnectProgress(this, theme);
        detailSlot.addView(progress, new FrameLayout.LayoutParams(
                dp(Math.max(160, Math.min(logoWidth - 30, 296))), -2, Gravity.CENTER));
        center.addView(detailSlot, margins(0, 2, 0));

        action = new Button(this);
        action.setId(View.generateViewId());
        action.setAllCaps(false);
        action.setTextSize(17);
        action.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        action.setLetterSpacing(0);
        action.setGravity(Gravity.CENTER);
        action.setMinWidth(dp(208));
        action.setMinHeight(dp(51));
        action.setPadding(dp(22), dp(9), dp(22), dp(9));
        action.setStateListAnimator(null);
        action.setBackgroundTintList(null);
        action.setOnClickListener(view -> toggle());
        LinearLayout.LayoutParams actionSize = new LinearLayout.LayoutParams(-2, -2);
        actionSize.topMargin = dp(11);
        center.addView(action, actionSize);

        quickActions = row();
        quickActions.setGravity(Gravity.CENTER);
        TextView check = button(getString(R.string.quick_check), theme.tint, theme.accent);
        buttonIcon(check, RouteGlyph.PULSE, theme.accent);
        check.setContentDescription(getString(R.string.check_connection));
        check.setOnClickListener(v -> ConnectionCheck.show(this));
        quickActions.addView(check, new LinearLayout.LayoutParams(-2, -2));
        retry = button("", theme.tint, theme.accent);
        buttonIcon(retry, RouteGlyph.NEW_EXIT, theme.accent);
        retry.setOnClickListener(v -> {
            if (RouteVpn.captureFailed()) applyRules();
            else if (Traffic.canReconnect) {
                retry.setEnabled(false);
                startService(new Intent(this, RouteVpn.class).setAction(RouteVpn.RECONNECT));
            }
        });
        LinearLayout.LayoutParams retrySize = new LinearLayout.LayoutParams(-2, -2);
        retrySize.setMarginStart(dp(8));
        quickActions.addView(retry, retrySize);
        center.addView(quickActions, margins(0, 11, 0));
        applyHome = button(getString(R.string.apply_rules), theme.primary, theme.onPrimary);
        applyHome.setOnClickListener(v -> applyRules());
        center.addView(applyHome, new LinearLayout.LayoutParams(-2, -2));

        addHomeSpace(center, .30f);
        homeRouteDiagram = new HomeRouteDiagram(this, theme, this::showNode);
        LinearLayout.LayoutParams detail = new LinearLayout.LayoutParams(dp(Math.min(logoWidth, 420)), -2);
        detail.topMargin = dp(19);
        center.addView(homeRouteDiagram, detail);
        addHomeSpace(center, .20f);
        return viewport;
    }

    private void showNode(int index) {
        int[] titles = {R.string.home_device, R.string.home_tor, R.string.home_destination};
        int[] hints = {R.string.node_device_hint, R.string.node_tor_hint, R.string.node_destination_hint};
        int[] symbols = {RouteGlyph.DEVICE, RouteGlyph.SHIELD_CHECK, RouteGlyph.COUNTRY};
        int[] actions = {R.string.rules, R.string.check_connection, R.string.routes};
        VeilSheet sheet = nodeSheet = new VeilSheet(this, theme, titles[index], true);
        LinearLayout box = panel();
        TextView head = text("", 17, theme.accent, true);
        buttonIcon(head, symbols[index], theme.accent);
        TextView detail = text("", 14, theme.text, false);
        box.addView(head, match());
        box.addView(detail, margins(0, 7, 0));
        sheet.body().addView(box, match());
        sheet.body().addView(text(getString(hints[index]), 14, theme.muted, false), margins(0, 12, 3));
        refreshNode = () -> {
            if (index == 0) {
                setText(head, getString(Traffic.capturing ? R.string.node_vpn_ready
                        : Traffic.running ? R.string.node_vpn_wait : R.string.vpn_off));
                Rules.RoutingState state = RouteVpn.activeRouting();
                if (state == null) state = rules.routingState();
                String counts = getString(R.string.node_counts, Collections.frequency(state.apps.values(), Rules.ALL),
                        state.domains.size() + state.directSites.size());
                setText(detail, pendingRules ? counts + "\n" + getString(R.string.pending_hint) : counts);
            } else if (index == 1) {
                setText(head, Traffic.running ? UiMessages.display(this, Traffic.status) : getString(R.string.vpn_off));
                long since = Traffic.onlineSince;
                setText(detail, since == 0 ? bridgeSummary() : getString(R.string.node_duration,
                        DateUtils.formatElapsedTime(Math.max(0, SystemClock.elapsedRealtime() - since) / 1000)));
            } else {
                List<Traffic.Entry> latest = Traffic.latest();
                if (Traffic.privateMode || latest.isEmpty()) {
                    setText(head, getString(Traffic.privateMode ? R.string.private_mode : R.string.routes_empty));
                    setText(detail, getString(Traffic.privateMode ? R.string.private_empty : R.string.node_no_data));
                } else {
                    Traffic.Entry entry = latest.get(0);
                    setText(head, entry.host);
                    setText(detail, getString(R.string.node_recent) + " · " + routeTime(entry)
                            + "\n" + (entry.tor ? "Tor · " : "") + routeText(entry));
                }
            }
        };
        refreshNode.run();
        sheet.addAction(R.string.close, false, sheet::dismiss);
        sheet.addAction(actions[index], true, () -> {
            sheet.dismiss();
            if (index == 1) ConnectionCheck.show(this);
            else showTab(index == 0 ? RULES : ROUTES);
        });
        sheet.setOnDismissListener(d -> {
            if (nodeSheet == sheet) { refreshNode = null; nodeSheet = null; }
        });
        sheet.show();
    }

    private void addHomeSpace(LinearLayout parent, float weight) {
        Space space = new Space(this);
        parent.addView(space, new LinearLayout.LayoutParams(1, 0, weight));
    }

    private void showRuleList(boolean sites) {
        siteRules = sites;
        showTab(RULES);
    }

    private int swipePosition() {
        if (tab == RULES) return siteRules ? SWIPE_SITES : RULES;
        return tab > RULES ? tab + 1 : tab;
    }

    private void swipeToAdjacentPage(int step) {
        int position = swipePosition() + step;
        int destination = SWIPE_TABS[position];
        if (destination == RULES) showRuleList(position == SWIPE_SITES);
        else showTab(destination);
    }

    private void showTab(int selected) {
        swipeStage.finishMotion();
        View focused = getCurrentFocus();
        if (focused instanceof EditText) {
            getSystemService(android.view.inputmethod.InputMethodManager.class)
                    .hideSoftInputFromWindow(focused.getWindowToken(), 0);
            root.requestFocus();
        }
        tab = selected;
        if (tab != ROUTES) previousUsage = null;
        boolean isHome = tab == HOME;
        homeBackdrop.setVisibility(isHome ? View.VISIBLE : View.GONE);
        root.setBackground(isHome ? null : sectionBackground);
        getWindow().setStatusBarColor(isHome ? (theme.light ? 0xFFE4D8F7 : 0xFF170E28) : theme.background);
        sectionTitle.setText(isHome ? getString(R.string.veil_name) : getString(TABS[tab]));
        sectionTitle.setTextColor(isHome ? (theme.light ? 0xFF1A0939 : 0xFFDCB6FF) : theme.text);
        headerLogo.setVisibility(isHome ? View.VISIBLE : View.GONE);
        tagline.setVisibility(isHome ? View.VISIBLE : View.GONE);
        home.setVisibility(isHome ? View.VISIBLE : View.GONE);
        appsPage.setVisibility(showingApps() ? View.VISIBLE : View.GONE);
        scroll.setVerticalScrollBarEnabled(tab != SETTINGS);
        routesPage.setVisibility(tab == ROUTES ? View.VISIBLE : View.GONE);
        scroll.setVisibility(isHome || showingApps() || tab == ROUTES ? View.GONE : View.VISIBLE);
        ruleNav.setVisibility(tab == RULES ? View.VISIBLE : View.GONE);
        batchButton.setVisibility(tab == RULES ? View.VISIBLE : View.GONE);
        aboutButton.setVisibility(tab == SETTINGS ? View.VISIBLE : View.GONE);
        tabBar.removeAllViews();
        for (int i = 0; i < TABS.length; i++) {
            int destination = i;
            boolean selectedTab = tab == i;
            int color = selectedTab ? theme.accent : theme.muted;
            LinearLayout cell = column();
            cell.setGravity(Gravity.CENTER);
            cell.setBackground(ripple(Color.TRANSPARENT, 15));
            cell.setSelected(selectedTab);
            cell.setFocusable(true);
            cell.setMinimumHeight(dp(54));
            cell.setOnClickListener(v -> showTab(destination));
            ImageView icon = new ImageView(this);
            icon.setImageDrawable(new RouteGlyph(TAB_ICONS[i], color, dp(21)));
            icon.setScaleType(ImageView.ScaleType.CENTER);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            if (selectedTab) icon.setBackground(shape(theme.tint, 14));
            cell.addView(icon, new LinearLayout.LayoutParams(dp(48), dp(27)));
            TextView label = text(getString(TABS[i]), 11, color, selectedTab);
            label.setGravity(Gravity.CENTER);
            cell.addView(label, margins(0, 5, 0));
            tabBar.addView(cell, new LinearLayout.LayoutParams(0, -2, 1));
        }
        refreshRuleNav();
        scroll.scrollTo(0, 0);
        body.removeAllViews();
        bridgeDescription = null;
        latencyLabels.clear();
        siteConnections.clear();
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
        pendingBar = null;
        if (tab != RULES) return;
        ruleNav.addView(new RuleTabs(), match());
        pendingBar = row();
        pendingBar.setBackground(shape(theme.tint, 14));
        pendingBar.setPadding(dp(12), dp(3), dp(3), dp(3));
        TextView caption = text(getString(R.string.pending_hint), 13, theme.accent, false);
        caption.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        pendingBar.addView(caption, weighted());
        applyChanges = button(getString(R.string.apply_now), theme.primary, theme.onPrimary);
        applyChanges.setOnClickListener(v -> applyRules());
        pendingBar.addView(applyChanges);
        ruleNav.addView(pendingBar, margins(0, 7, 0));
        if (siteRules) {
            LinearLayout tools = row();
            tools.addView(searchField(R.string.find_site, siteFilter, value -> {
                siteFilter = value;
                visibleSites = SITE_PAGE;
                buildSites();
                scroll.scrollTo(0, 0);
            }), weighted());
            TextView add = button(getString(R.string.add), theme.primary, theme.onPrimary);
            buttonIcon(add, RouteGlyph.ADD, theme.onPrimary);
            add.setContentDescription(getString(R.string.add_site));
            add.setOnClickListener(v -> editDomain(null));
            LinearLayout.LayoutParams addSize = new LinearLayout.LayoutParams(-2, -2);
            addSize.setMarginStart(dp(8));
            tools.addView(add, addSize);
            ruleNav.addView(tools, margins(0, 9, 0));
        }
    }

    private void bulkRules() {
        boolean apps = !siteRules;
        if (apps && installedApps == null) { toast(getString(R.string.apps_loading)); return; }
        List<InstalledApp> available = new ArrayList<>();
        Set<String> enabled = new HashSet<>();
        Rules.RoutingState before = rules.routingState();
        if (apps) {
            before.apps.forEach((key, mode) -> { if (mode == Rules.ALL) enabled.add(key); });
            available.addAll(installedApps);
            available.sort(Comparator.comparing(a -> !enabled.contains(a.packageName)));
        } else {
            TreeSet<String> allSites = new TreeSet<>(before.domains);
            allSites.addAll(before.directSites);
            for (String site : allSites) {
                available.add(new InstalledApp(site, IDN.toUnicode(site), null));
                enabled.add(site);
            }
        }
        if (available.isEmpty()) { toast(getString(apps ? R.string.apps_empty : R.string.bulk_no_sites)); return; }
        VeilSheet sheet = new VeilSheet(this, theme, apps ? R.string.apps : R.string.sites, false);
        LinearLayout layout = sheet.body();
        Set<String> selected = new java.util.LinkedHashSet<>();
        List<InstalledApp> visible = new ArrayList<>();
        LinearLayout top = row();
        TextView selectAll = button(getString(R.string.bulk_all), theme.tint, theme.accent);
        TextView clear = button(getString(R.string.bulk_clear), Color.TRANSPARENT, theme.muted);
        top.addView(selectAll, weighted());
        top.addView(clear);
        ListView choices = new ListView(this);
        choices.setDivider(null);
        choices.setSelector(android.R.color.transparent);
        TextView noResults = empty(getString(R.string.no_matches));
        sheet.addAction(R.string.cancel, false, sheet::dismiss);
        Button edit = sheet.addAction(R.string.bulk_modify, true, null);
        Runnable count = () -> {
            edit.setEnabled(!selected.isEmpty());
            edit.setAlpha(selected.isEmpty() ? .55f : 1f);
            clear.setEnabled(!selected.isEmpty());
            clear.setAlpha(selected.isEmpty() ? .45f : 1f);
            edit.setText(getString(R.string.bulk_modify) + " · " + selected.size());
            selectAll.setText(getString(R.string.bulk_all) + " · " + visible.size());
            selectAll.setEnabled(!visible.isEmpty());
        };
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return visible.size(); }
            @Override public InstalledApp getItem(int i) { return visible.get(i); }
            @Override public long getItemId(int i) { return i; }
            @Override public View getView(int i, View recycled, ViewGroup parent) {
                InstalledApp option = getItem(i);
                String key = option.packageName;
                boolean marked = selected.contains(key);
                LinearLayout line = row();
                line.setMinimumHeight(dp(59));
                line.setPadding(dp(9), 0, dp(7), 0);
                line.setBackground(ripple(marked ? theme.tint : Color.TRANSPARENT, 14));
                ImageView icon = new ImageView(MainActivity.this);
                Drawable.ConstantState visual = option.icon == null ? null : option.icon.getConstantState();
                icon.setImageDrawable(visual != null ? visual.newDrawable(getResources()) :
                        new RouteGlyph(apps ? RouteGlyph.GRID : RouteGlyph.COUNTRY, theme.accent, dp(21)));
                line.addView(icon, new LinearLayout.LayoutParams(dp(30), dp(30)));
                LinearLayout description = column();
                description.setPadding(dp(12), dp(7), dp(4), dp(7));
                description.addView(text(option.label, 15, theme.text, true), match());
                String code = apps ? before.countries.forApp(key) : before.countries.forSite(key);
                String note = apps ? (enabled.contains(key) ? getString(R.string.veil_all_tcp) : key)
                        : before.directSites.contains(key) ? getString(R.string.direct)
                        : key.endsWith(".onion") ? getString(R.string.onion_service) : getString(R.string.auto);
                if (code != null) note = getString(R.string.site_exit, ExitCountryPicker.label(MainActivity.this, code));
                description.addView(text(note, 12, theme.muted, false), match());
                line.addView(description, weighted());
                CheckBox box = new CheckBox(MainActivity.this);
                box.setChecked(marked);
                box.setClickable(false);
                box.setFocusable(false);
                line.addView(box);
                line.setFocusable(true);
                line.setOnClickListener(v -> {
                    if (!selected.remove(key)) selected.add(key);
                    box.setChecked(selected.contains(key));
                    line.setBackground(ripple(box.isChecked() ? theme.tint : Color.TRANSPARENT, 14));
                    count.run();
                });
                return line;
            }
        };
        choices.setAdapter(adapter);
        Consumer<String> search = input -> {
            String q = input.trim().toLowerCase(Locale.ROOT);
            visible.clear();
            for (InstalledApp a : available)
                if (a.label.toLowerCase(Locale.ROOT).contains(q) || a.packageName.toLowerCase(Locale.ROOT).contains(q))
                    visible.add(a);
            adapter.notifyDataSetChanged();
            choices.setSelection(0);
            noResults.setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);
            count.run();
        };
        String query = apps ? filter : siteFilter;
        layout.addView(searchField(apps ? R.string.find_app : R.string.find_site, query, search), match());
        layout.addView(top, margins(0, 9, 4));
        layout.addView(noResults, match());
        layout.addView(choices, new LinearLayout.LayoutParams(-1, 0, 1));
        selectAll.setOnClickListener(v -> {
            for (InstalledApp a : visible) selected.add(a.packageName);
            adapter.notifyDataSetChanged();
            count.run();
        });
        clear.setOnClickListener(v -> {
            selected.clear();
            adapter.notifyDataSetChanged();
            count.run();
        });
        edit.setOnClickListener(v -> bulkActions(sheet, new HashSet<>(selected), apps));
        search.accept(query);
        top.setFocusableInTouchMode(true);
        top.requestFocus();
        sheet.show();
    }

    private void bulkActions(VeilSheet list, Set<String> keys, boolean apps) {
        VeilSheet actions = new VeilSheet(this, theme, R.string.bulk_title, true);
        LinearLayout content = actions.body();
        String count = getString(R.string.bulk_count, keys.size());
        content.addView(text(count, 15, theme.accent, true), margins(0, 0, 8));
        if (apps) content.addView(settingsItem(RouteGlyph.SHIELD, getString(R.string.veil_all_tcp), null,
                () -> confirmBatch(list, actions, keys, true, RuleBatch.ENABLE, null)), match());
        if (!apps && !Collections.disjoint(keys, rules.directSites())) {
            content.addView(text(getString(R.string.direct_hint), 14, theme.muted, false), margins(0, 8, 8));
        } else if (apps || keys.stream().noneMatch(k -> k.endsWith(".onion"))) {
            content.addView(settingsItem(RouteGlyph.COUNTRY, getString(R.string.exit_country), null,
                    () -> ExitCountryPicker.forGroup(this, rules, apps, count,
                            code -> confirmBatch(list, actions, keys, apps, RuleBatch.COUNTRY, code))), match());
        } else content.addView(text(getString(R.string.bulk_onion), 14, theme.muted, false), margins(0, 8, 8));
        content.addView(settingsItem(RouteGlyph.DELETE, getString(apps ? R.string.bulk_disable : R.string.bulk_remove),
                null, () -> confirmBatch(list, actions, keys, apps, RuleBatch.REMOVE, null)), match());
        actions.addAction(R.string.cancel, false, actions::dismiss);
        actions.show();
    }

    private void confirmBatch(VeilSheet list, VeilSheet actions, Set<String> keys,
                              boolean apps, RuleBatch action, String country) {
        int title = action == RuleBatch.COUNTRY ? R.string.exit_country : action == RuleBatch.ENABLE
                ? R.string.veil_all_tcp : apps ? R.string.bulk_disable : R.string.bulk_remove;
        VeilSheet confirm = new VeilSheet(this, theme, title, true);
        String message = getString(R.string.bulk_count, keys.size());
        if (action == RuleBatch.COUNTRY) {
            message += "\n" + ExitCountryPicker.label(this, country);
            if (apps && country != null) message += "\n" + getString(R.string.bulk_forces_tor);
        } else if (action == RuleBatch.REMOVE) {
            message += "\n" + getString(apps ? R.string.bulk_disable_hint : R.string.bulk_remove_hint);
        }
        if (Traffic.running) message += "\n\n" + getString(R.string.pending_hint);
        confirm.body().addView(text(message, 15, theme.text, false), match());
        confirm.addAction(R.string.cancel, false, confirm::dismiss);
        confirm.addAction(R.string.save, true, () -> {
            try {
                if (!rules.applyBatch(action, keys, apps, country)) { toast(getString(R.string.keep_rule)); return; }
            } catch (IllegalArgumentException e) { toast(getString(R.string.bulk_invalid)); return; }
            confirm.dismiss();
            actions.dismiss();
            list.dismiss();
            if (apps) populateApps(); else buildSites();
            updateConfigSummary();
            sync();
            toast(getString(R.string.bulk_done, keys.size()));
        });
        confirm.show();
    }

    private void applyRules() {
        if (!Traffic.running || RouteVpn.applyingRules()) return;
        if (!rules.hasRouteSettings()) {
            toast(getString(R.string.keep_rule));
            return;
        }
        startService(new Intent(this, RouteVpn.class).setAction(RouteVpn.APPLY_RULES));
    }

    private final class RuleTabs extends LinearLayout {
        private final String[] names = {getString(R.string.apps), getString(R.string.sites)};
        private final LinearLayout[] tabs = new LinearLayout[names.length];
        private final TextView[] counts = new TextView[names.length];

        RuleTabs() {
            super(MainActivity.this);
            setPadding(dp(3), dp(3), dp(3), dp(3));
            setBackground(surface(theme.card, 16));
            for (int i = 0; i < names.length; i++) {
                boolean sites = i == 1;
                boolean selected = sites == siteRules;
                LinearLayout target = row();
                target.setGravity(Gravity.CENTER);
                target.setPadding(dp(3), dp(4), dp(3), dp(4));
                target.setMinimumHeight(dp(48));
                target.setBackground(ripple(selected ? theme.tint : Color.TRANSPARENT, 13));
                target.setSelected(selected);
                target.setFocusable(true);
                target.setOnClickListener(view -> showRuleList(sites));
                target.setAccessibilityDelegate(new View.AccessibilityDelegate() {
                    @Override public void onInitializeAccessibilityNodeInfo(View view,
                            android.view.accessibility.AccessibilityNodeInfo info) {
                        super.onInitializeAccessibilityNodeInfo(view, info);
                        info.setClassName(Button.class.getName());
                    }
                });
                TextView name = text(names[i], 13, selected ? theme.accent : theme.muted, true);
                name.setGravity(Gravity.CENTER);
                name.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                target.addView(name, new LinearLayout.LayoutParams(-2, -2));
                TextView count = text("", 10, selected ? theme.accent : theme.muted, true);
                count.setGravity(Gravity.CENTER);
                count.setMinWidth(dp(20));
                count.setMinHeight(dp(20));
                count.setPadding(dp(4), 0, dp(4), 0);
                count.setBackground(shape(selected ? theme.card : theme.input, 20));
                count.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
                LinearLayout.LayoutParams countSize = new LinearLayout.LayoutParams(-2, -2);
                countSize.setMarginStart(dp(6));
                target.addView(count, countSize);
                tabs[i] = target;
                counts[i] = count;
                addView(target, weighted());
            }
        }

        void setCounts(int appCount, int siteCount) {
            java.text.NumberFormat number = java.text.NumberFormat.getIntegerInstance(AppLanguage.locale(MainActivity.this));
            int[] sizes = {appCount, siteCount};
            for (int i = 0; i < sizes.length; i++) {
                String count = number.format(sizes[i]);
                setText(counts[i], count);
                tabs[i].setContentDescription(names[i] + " · " + count);
            }
        }
    }

    @Override public void onBackPressed() {
        if (tab != HOME) showTab(HOME);
        else super.onBackPressed();
    }

    private EditText searchField(int hint, String initial, Consumer<String> onChange) {
        EditText search = input(getString(hint));
        search.setSingleLine(true);
        search.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        search.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                | android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        search.setMinimumHeight(dp(48));
        search.setBackground(surface(theme.input, 14));
        search.setCompoundDrawablesRelative(new RouteGlyph(RouteGlyph.SEARCH, theme.accent, dp(19)), null, null, null);
        search.setCompoundDrawablePadding(dp(9));
        search.setText(initial);
        search.setSelection(search.length());
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                onChange.accept(s.toString());
            }
            public void afterTextChanged(Editable s) {}
        });
        return search;
    }

    private void buildApps() {
        appsPage = column();
        appsPage.setPadding(dp(20), 0, dp(20), 0);
        appsPage.addView(searchField(R.string.find_app, filter, value -> {
            filter = value;
            populateApps();
            appsList.setSelection(0);
        }), margins(0, 0, 9));
        FrameLayout content = new FrameLayout(this);
        appsPage.addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        appsList = new ListView(this);
        appsList.setHorizontalScrollBarEnabled(false);
        appsList.setDivider(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        appsList.setDividerHeight(dp(7));
        appsList.setSelector(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        appsList.setPadding(0, 0, 0, dp(14));
        appsList.setClipToPadding(false);
        appsList.setItemsCanFocus(true);
        appsAdapter = new AppsAdapter();
        appsList.setAdapter(appsAdapter);
        content.addView(appsList, new FrameLayout.LayoutParams(-1, -1));

        appsLoading = column();
        appsLoading.setGravity(Gravity.CENTER);
        ProgressBar spinner = new ProgressBar(this);
        spinner.setIndeterminateTintList(ColorStateList.valueOf(theme.accent));
        spinner.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        appsLoading.addView(spinner, new LinearLayout.LayoutParams(dp(32), dp(32)));
        TextView loading = text(getString(R.string.apps_loading), 14, theme.muted, false);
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
        List<AppItem> routed = new ArrayList<>();
        List<AppItem> remaining = new ArrayList<>();
        for (InstalledApp info : installedApps) {
            String name = info.packageName;
            if (!info.label.toLowerCase(Locale.ROOT).contains(query) && !name.toLowerCase(Locale.ROOT).contains(query)) continue;
            int mode = modes.getOrDefault(name, 0);
            String country = mode == 0 ? null : countries.forApp(name);
            String detail = modeName(mode, installedBrowsers.contains(name));
            String recent = null;
            if (mode != 0) detail = getString(R.string.app_mode_exit, detail, ExitCountryPicker.label(this, country));
            if (mode != 0 && Traffic.running) {
                recent = getString(R.string.waiting_traffic);
                for (Traffic.Entry entry : entries) {
                    if (!entry.tor || !Rules.ownsApp(entry.owner, name)) continue;
                    recent = getString(R.string.last_exit, routeText(entry));
                    break;
                }
            }
            (mode == Rules.ALL ? routed : remaining).add(new AppItem(info, mode, detail, recent, country));
        }
        List<AppItem> items = new ArrayList<>(routed.size() + remaining.size() + 2);
        if (!routed.isEmpty()) {
            items.add(new AppItem(null, 0, getString(R.string.apps_in_vpn), null, null));
            items.addAll(routed);
        }
        if (!remaining.isEmpty()) {
            items.add(new AppItem(null, 0, getString(R.string.apps_other), null, null));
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
        final String country;

        AppItem(InstalledApp app, int mode, String detail, String recent, String country) {
            this.app = app;
            this.mode = mode;
            this.detail = detail;
            this.recent = recent;
            this.country = country;
        }

        boolean sameContent(AppItem other) {
            return app == other.app && mode == other.mode && detail.equals(other.detail)
                    && Objects.equals(recent, other.recent) && Objects.equals(country, other.country);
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
                TextView heading = recycled == null ? text("", 12, theme.accent, true) : (TextView) recycled;
                heading.setPadding(0, dp(5), 0, dp(2));
                heading.setAccessibilityHeading(true);
                setText(heading, item.detail);
                return heading;
            }
            AppRow row = recycled == null ? new AppRow() : (AppRow) recycled;
            row.bind(item, ready);
            return row;
        }
    }

    private final class AppRow extends LinearLayout {
        private final ImageView icon;
        private final TextView label;
        private final TextView flag;
        private final TextView detail;
        private final TextView recent;
        private final ImageButton countryAction;
        private final ImageButton rotateAction;
        private final Switch routing;
        private AppItem item;
        private boolean bindingRouting;

        AppRow() {
            super(MainActivity.this);
            setOrientation(LinearLayout.VERTICAL);
            setBackground(surface(theme.card, 16));
            setPadding(dp(10), dp(6), dp(9), dp(6));
            setMinimumHeight(dp(62));
            LinearLayout header = row();
            addView(header, match());
            icon = new ImageView(MainActivity.this);
            icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams iconSize = new LinearLayout.LayoutParams(dp(36), dp(36));
            iconSize.setMarginEnd(dp(10));
            header.addView(icon, iconSize);
            LinearLayout lines = column();
            label = text("", 15, theme.text, true);
            flag = countryFlag();
            detail = text("", 11, theme.muted, false);
            recent = text("", 11, theme.muted, false);
            lines.addView(ruleTitle(label, flag));
            lines.addView(detail);
            lines.addView(recent);
            header.addView(lines, weighted());
            LinearLayout controls = row();
            controls.setGravity(Gravity.END | Gravity.CENTER_VERTICAL);
            Configuration config = getResources().getConfiguration();
            if (config.screenWidthDp < 350 || config.fontScale >= 1.35f) addView(controls, match());
            else header.addView(controls);
            countryAction = ruleIconAction(RouteGlyph.COUNTRY, "",
                    () -> chooseExitCountry(item.app.packageName, item.app.label, true));
            controls.addView(countryAction);
            rotateAction = ruleIconAction(RouteGlyph.NEW_EXIT, "", () -> rotateExit(item.app.packageName, true));
            controls.addView(rotateAction);
            routing = new Switch(MainActivity.this);
            routing.setShowText(false);
            routing.setGravity(Gravity.CENTER_VERTICAL);
            routing.setSwitchMinWidth(dp(39));
            routing.setSplitTrack(false);
            routing.setTrackTintList(null);
            routing.setThumbTintList(null);
            int[] checkedState = {android.R.attr.state_checked};
            StateListDrawable track = new StateListDrawable();
            track.addState(checkedState, routingTrack(theme.light ? theme.primary : 0xFF794FB7,
                    theme.light ? theme.primary : 0xFFAA84E3));
            track.addState(new int[0], routingTrack(theme.light ? 0xFFE8DBF2 : 0xFF533E6B,
                    theme.light ? 0xFFA086B8 : 0xFF947AAE));
            routing.setTrackDrawable(track);
            StateListDrawable thumb = new StateListDrawable();
            thumb.addState(checkedState, routingThumb(theme.light ? Color.WHITE : 0xFFF8EFFF));
            thumb.addState(new int[0], routingThumb(theme.light ? 0xFF624A78 : 0xFFE1CBF6));
            routing.setThumbDrawable(thumb);
            routing.setOnCheckedChangeListener((button, checked) -> {
                if (bindingRouting || item == null) return;
                rules.setAppMode(item.app.packageName, checked ? Rules.ALL : 0);
                populateApps();
                updateConfigSummary();
                sync();
            });
            controls.addView(routing, new LinearLayout.LayoutParams(dp(49), dp(48)));
        }

        private GradientDrawable routingTrack(int fill, int stroke) {
            GradientDrawable track = shape(fill, 12);
            track.setSize(dp(39), dp(22));
            track.setStroke(dp(1), stroke);
            return track;
        }

        private InsetDrawable routingThumb(int color) {
            GradientDrawable thumb = oval(color, Color.TRANSPARENT);
            thumb.setSize(dp(18), dp(18));
            return new InsetDrawable(thumb, dp(2));
        }

        void bind(AppItem next, boolean ready) {
            if (item == null || item.app != next.app) {
                Drawable source = next.app.icon;
                Drawable.ConstantState state = source == null ? null : source.getConstantState();
                icon.setImageDrawable(state == null ? source : state.newDrawable(getResources()));
            }
            item = next;
            setText(label, item.app.label);
            bindCountryFlag(flag, item.country);
            setText(detail, item.detail);
            recent.setVisibility(item.recent == null ? View.GONE : View.VISIBLE);
            if (item.recent != null) {
                bindLatency(Traffic.capturing ? Traffic.latestLatencies() : Collections.emptyList());
            }
            countryAction.setVisibility(item.mode != 0 ? View.VISIBLE : View.GONE);
            describeAction(countryAction, getString(R.string.app_exit_country, item.app.label));
            boolean canRotate = ready && item.mode != 0 && RouteVpn.hasActiveRule(item.app.packageName, true);
            rotateAction.setVisibility(canRotate ? View.VISIBLE : View.GONE);
            describeAction(rotateAction, getString(R.string.app_new_exit, item.app.label));
            routing.setContentDescription(getString(R.string.veil_all_tcp) + " · " + item.app.label);
            bindRoutingChecked(item.mode == Rules.ALL);
        }

        private void bindRoutingChecked(boolean checked) {
            bindingRouting = true;
            routing.setChecked(checked);
            bindingRouting = false;
        }

        void bindLatency(List<Traffic.Latency> samples) {
            if (item.recent != null) setText(recent, item.recent + " · " + latencyText(samples, item.app.packageName));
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

    private boolean torReady() {
        return Traffic.running && Traffic.status.startsWith("Tor подключён") &&
                !ExternalTor.READY_STATUS.equals(Traffic.status);
    }

    private TextView countryFlag() {
        TextView flag = text("", 16, theme.text, false);
        flag.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return flag;
    }

    private LinearLayout ruleTitle(TextView title, TextView flag) {
        LinearLayout label = row();
        LinearLayout.LayoutParams flagSize = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flagSize.setMarginEnd(dp(6));
        label.addView(flag, flagSize);
        label.addView(title, weighted());
        return label;
    }

    private void bindCountryFlag(TextView flag, String code) {
        flag.setVisibility(code == null ? View.GONE : View.VISIBLE);
        if (code == null) return;
        int first = 0x1F1E6 + code.charAt(0) - 'A';
        int second = 0x1F1E6 + code.charAt(1) - 'A';
        setText(flag, new String(new int[]{first, second}, 0, 2));
    }

    private void chooseExitCountry(String key, String label, boolean app) {
        ExitCountryPicker.show(this, rules, key, app, label, () -> {
            if (app) populateApps();
            else buildSites();
            updateConfigSummary();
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
        siteConnections.clear();
        body.removeAllViews();
        TreeSet<String> domains = rules.domains();
        listedDomains = new HashSet<>(domains);
        listedDirect = rules.directSites();
        domains.addAll(listedDirect);
        String query = siteFilter.trim().toLowerCase(Locale.ROOT);
        boolean running = Traffic.running;
        boolean ready = torReady();
        Rules.ExitCountries countries = rules.exitCountries();
        for (String domain : domains) {
            if (!domain.contains(query) && !IDN.toUnicode(domain).toLowerCase(Locale.ROOT).contains(query)) continue;
            if (body.getChildCount() >= visibleSites) {
                TextView more = button(getString(R.string.more_sites), theme.tint, theme.accent);
                more.setOnClickListener(v -> {
                    visibleSites += SITE_PAGE;
                    buildSites();
                });
                body.addView(more, margins(0, 0, 12));
                break;
            }
            LinearLayout site = column();
            site.setBackground(surface(theme.card, 20));
            site.setPadding(dp(12), dp(11), dp(12), dp(8));
            boolean direct = listedDirect.contains(domain);
            boolean onion = domain.endsWith(".onion");
            String country = onion ? null : countries.forSite(domain);
            TextView flag = countryFlag();
            bindCountryFlag(flag, country);

            LinearLayout intro = row();
            intro.setGravity(Gravity.TOP);
            ImageView globe = new ImageView(this);
            globe.setImageDrawable(ruleGlyphTile(RouteGlyph.COUNTRY, 38, 22));
            globe.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            LinearLayout.LayoutParams globeSize = new LinearLayout.LayoutParams(dp(38), dp(38));
            globeSize.setMarginEnd(dp(10));
            intro.addView(globe, globeSize);

            LinearLayout details = column();
            LinearLayout titleRow = row();
            titleRow.setGravity(Gravity.TOP);
            titleRow.addView(ruleTitle(text(domain, 17, theme.text, true), flag), weighted());
            String detail = direct ? getString(R.string.direct) : onion ? getString(R.string.onion_service)
                    : getString(R.string.site_exit, ExitCountryPicker.label(this, country));
            TextView badge = chip(detail, direct ? theme.primary : theme.tint, direct ? theme.onPrimary : theme.accent);
            badge.setTextSize(10);
            badge.setMaxWidth(dp(108));
            badge.setPadding(dp(7), dp(4), dp(7), dp(4));
            badge.setGravity(Gravity.CENTER);
            LinearLayout.LayoutParams badgeSize = new LinearLayout.LayoutParams(-2, -2);
            badgeSize.setMarginStart(dp(5));
            titleRow.addView(badge, badgeSize);
            details.addView(titleRow, match());
            if (running) {
                LinearLayout connection = row();
                TextView recent = text("", 11, theme.muted, false);
                siteConnections.put(domain, recent);
                connection.addView(recent, weighted());
                if (!direct) addLatency(connection, domain);
                details.addView(connection, margins(0, 2, 0));
            }
            intro.addView(details, weighted());
            site.addView(intro, match());

            LinearLayout.LayoutParams lineSize = new LinearLayout.LayoutParams(-1, dp(1));
            lineSize.setMargins(0, dp(9), 0, dp(3));
            site.addView(divider(), lineSize);
            LinearLayout actions = row();
            actions.setGravity(Gravity.TOP);
            addSiteAction(actions, RouteGlyph.EDIT, R.string.rule_edit_short, getString(R.string.edit_site),
                    () -> editDomain(domain));
            addSiteAction(actions, RouteGlyph.DELETE, R.string.rule_delete_short, getString(R.string.delete_rule),
                    () -> confirmDeleteDomain(domain));
            if (!onion && !direct) {
                addSiteAction(actions, RouteGlyph.COUNTRY, R.string.rule_country_short,
                        getString(R.string.app_exit_country, domain), () -> chooseExitCountry(domain, domain, false));
            }
            if (!direct && ready && RouteVpn.hasActiveRule(domain, false)) {
                addSiteAction(actions, RouteGlyph.NEW_EXIT, R.string.rule_rotate_short,
                        getString(R.string.app_new_exit, domain), () -> rotateExit(domain, false));
            }
            if (!direct) addSiteAction(actions, RouteGlyph.COPY_OPEN, R.string.rule_open_short,
                    getString(R.string.copy_launch_browser), () -> openSiteInTorBrowser(domain));
            site.addView(actions, match());
            body.addView(site, margins(0, 0, 12));
        }
        if (domains.isEmpty()) body.addView(empty(getString(R.string.sites_empty)));
        else if (body.getChildCount() == 0) body.addView(empty(getString(R.string.no_matches)));
        updateSiteConnections();
    }

    private void updateSiteConnections() {
        if (siteConnections.isEmpty()) return;
        Map<String, Traffic.Entry> latest = new HashMap<>();
        for (Traffic.Entry entry : Traffic.latest()) {
            String domain = listedDirect.contains(entry.host) ? entry.host : Rules.matchingDomain(listedDomains, entry.host);
            if (domain != null) latest.putIfAbsent(domain, entry);
        }
        siteConnections.forEach((domain, view) -> {
            Traffic.Entry entry = latest.get(domain);
            setText(view, entry == null ? getString(R.string.waiting_traffic) : routeText(entry));
        });
    }

    private Drawable ruleGlyphTile(int glyph, int tileSize, int iconSize) {
        android.graphics.drawable.LayerDrawable icon = new android.graphics.drawable.LayerDrawable(new Drawable[]{
                shape(theme.tint, 10), new RouteGlyph(glyph, theme.accent, dp(iconSize))
        });
        icon.setLayerSize(0, dp(tileSize), dp(tileSize));
        icon.setLayerSize(1, dp(iconSize), dp(iconSize));
        icon.setLayerGravity(1, Gravity.CENTER);
        icon.setBounds(0, 0, dp(tileSize), dp(tileSize));
        return icon;
    }

    private void addSiteAction(LinearLayout actions, int glyph, int shortLabel, String description, Runnable run) {
        TextView action = button(getString(shortLabel), Color.TRANSPARENT, theme.muted);
        action.setTextSize(9);
        action.setGravity(Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        action.setMinimumHeight(dp(48));
        action.setPadding(0, dp(4), 0, dp(3));
        action.setCompoundDrawables(null, ruleGlyphTile(glyph, 33, 19), null, null);
        action.setCompoundDrawablePadding(dp(3));
        action.setContentDescription(description);
        action.setTooltipText(description);
        action.setOnClickListener(view -> run.run());
        actions.addView(action, weighted());
    }

    private ImageButton ruleIconAction(int symbol, String description, Runnable onClick) {
        ImageButton button = new ImageButton(this);
        button.setLayoutParams(new LinearLayout.LayoutParams(dp(48), dp(48)));
        button.setBackgroundTintList(null);
        button.setBackground(new InsetDrawable(ripple(theme.tint, 10), dp(6)));
        button.setPadding(0, 0, 0, 0);
        button.setScaleType(ImageView.ScaleType.CENTER);
        button.setImageDrawable(new RouteGlyph(symbol, theme.accent, dp(21)));
        describeAction(button, description);
        button.setFocusable(true);
        button.setOnClickListener(view -> onClick.run());
        return button;
    }

    private void describeAction(ImageButton button, String description) {
        button.setContentDescription(description);
        button.setTooltipText(description);
    }

    private void confirmDeleteDomain(String domain) {
        new AlertDialog.Builder(this).setTitle(R.string.delete_rule).setMessage(domain)
                .setPositiveButton(R.string.delete_rule, (dialog, which) -> {
                    if (!rules.removeDomain(domain)) return;
                    buildSites();
                    updateConfigSummary();
                    sync();
                }).setNegativeButton(R.string.cancel, null).show();
    }

    private void editDomain(String domain) {
        boolean adding = domain == null;
        EditText edit = input("example.org");
        edit.setSingleLine(!adding);
        edit.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI
                | (adding ? InputType.TYPE_TEXT_FLAG_MULTI_LINE : 0));
        edit.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        edit.setMaxLines(adding ? 4 : 1);
        if (!adding) {
            edit.setText(domain);
            edit.setSelection(edit.length());
        }
        LinearLayout container = column();
        container.setPadding(dp(22), dp(8), dp(22), 0);
        container.addView(edit, match());
        CheckBox direct = option(R.string.direct_site);
        direct.setChecked(!adding && rules.directSites().contains(domain));
        container.addView(direct, match());
        TextView hint = text(getString(R.string.direct_hint), 13, theme.muted, false);
        hint.setVisibility(direct.isChecked() ? View.VISIBLE : View.GONE);
        direct.setOnCheckedChangeListener((box, checked) -> hint.setVisibility(checked ? View.VISIBLE : View.GONE));
        container.addView(hint, match());
        if (adding) container.addView(text(getString(R.string.batch_hint), 13, theme.muted, false), margins(0, 8, 0));
        TextView error = text("", 13, theme.light ? 0xFF8A2648 : 0xFFFFA8BE, false);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        error.setVisibility(View.GONE);
        container.addView(error, margins(0, 6, 0));
        edit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {}
            @Override public void afterTextChanged(Editable text) { error.setVisibility(View.GONE); }
        });
        AlertDialog dialog = new AlertDialog.Builder(this)
                .setTitle(adding ? R.string.add_site : R.string.edit_site).setView(container)
                .setPositiveButton(adding ? R.string.add : R.string.save, null)
                .setNegativeButton(R.string.cancel, null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(view -> {
            if (edit.length() > 32_768) {
                error.setText(R.string.batch_too_long);
                error.setVisibility(View.VISIBLE);
                return;
            }
            Rules.SiteBatch batch = new Rules.SiteBatch(edit.getText().toString());
            String message = null;
            if (batch.errorLine != 0) {
                message = getString(R.string.invalid_line, batch.errorLine);
            } else if (batch.domains.isEmpty() || (!adding && batch.domains.size() != 1)) {
                message = getString(R.string.domain_hint);
            } else if (direct.isChecked() && batch.domains.stream().anyMatch(host -> host.endsWith(".onion"))) {
                message = getString(R.string.why_onion);
            } else if (adding) {
                int saved = rules.addDomains(batch.domains, direct.isChecked());
                if (saved == 0) message = getString(R.string.domain_already_exists);
                else if (batch.domains.size() > 1) toast(getString(R.string.batch_added, saved));
            } else {
                String host = batch.domains.iterator().next();
                if (!rules.editDomain(domain, host, direct.isChecked())) message = getString(R.string.domain_already_exists);
            }
            if (message != null) {
                error.setText(message);
                error.setVisibility(View.VISIBLE);
                return;
            }
            dialog.dismiss();
            if (!siteFilter.isEmpty()) {
                siteFilter = "";
                showRuleList(true);
            } else {
                buildSites();
                updateConfigSummary();
                sync();
            }
        });
    }

    private final TextView[] routeTabs = new TextView[3];
    private ListView routeList;
    private TextView routesEmpty;
    private ImageButton clearRoutes;
    private final RoutesAdapter routesAdapter = new RoutesAdapter();

    private void buildRoutesPage() {
        routesPage = column();
        routesPage.setPadding(dp(20), 0, dp(20), 0);
        usageLine = button("", theme.tint, theme.accent);
        buttonIcon(usageLine, RouteGlyph.PULSE, theme.accent);
        usageLine.setOnClickListener(v -> showUsage());
        routesPage.addView(usageLine, margins(0, 0, 8));
        LinearLayout tools = routeTools = row();
        tools.addView(searchField(R.string.find_route, "", value -> {
            routeFilter = value;
            buildTraffic();
            routeList.setSelection(0);
        }), weighted());
        clearRoutes = ruleIconAction(RouteGlyph.DELETE, getString(R.string.clear_routes), () ->
                new AlertDialog.Builder(this).setTitle(R.string.clear_routes).setMessage(R.string.clear_hint)
                        .setNegativeButton(R.string.cancel, null)
                        .setPositiveButton(R.string.logs_clear, (dialog, which) -> {
                            Traffic.clearHistory();
                            buildTraffic();
                        }).show());
        tools.addView(clearRoutes);
        routesPage.addView(tools, match());
        LinearLayout modes = routeModes = row();
        modes.setPadding(dp(3), dp(3), dp(3), dp(3));
        modes.setBackground(surface(theme.card, 16));
        int[] labels = {R.string.filter_all, R.string.home_tor, R.string.direct};
        for (int i = 0; i < routeTabs.length; i++) {
            int index = i;
            TextView option = text(getString(labels[i]), 13, theme.muted, true);
            option.setGravity(Gravity.CENTER);
            option.setMinHeight(dp(43));
            option.setFocusable(true);
            option.setOnClickListener(v -> {
                routeMode = index;
                buildTraffic();
                routeList.setSelection(0);
            });
            routeTabs[i] = option;
            modes.addView(option, new LinearLayout.LayoutParams(0, -1, 1));
        }
        routesPage.addView(modes, margins(0, 10, 10));
        routesEmpty = empty("");
        routesPage.addView(routesEmpty, match());
        routeList = new ListView(this);
        routeList.setDivider(null);
        routeList.setAdapter(routesAdapter);
        routeList.setEmptyView(routesEmpty);
        routeList.setOnItemClickListener((parent, view, position, id) ->
                showRoute(routesAdapter.getItem(position)));
        routesPage.addView(routeList, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private void showRoute(Traffic.Entry entry) {
        VeilSheet sheet = new VeilSheet(this, theme, R.string.route_details, true);
        LinearLayout content = sheet.body();
        TextView host = text(entry.host, 19, theme.text, true);
        host.setTextIsSelectable(true);
        content.addView(host, match());
        String appName = "unknown".equals(entry.owner) ? getString(R.string.route_unknown_app) : entry.app;
        content.addView(text(appName + " · " + routeTime(entry), 14, theme.muted, false), margins(0, 6, 10));
        String path = (entry.tor ? "Tor · " : "") + routeText(entry);
        if (entry.exitIp != null) path += " · " + entry.exitIp;
        TextView details = text(path, 15, theme.accent, true);
        details.setTextIsSelectable(true);
        content.addView(details, match());
        if (entry.explanation != null) {
            content.addView(text(getString(R.string.why_route), 14, theme.accent, true), margins(0, 16, 4));
            content.addView(text(entry.explanation.describe(this), 15, theme.text, false), match());
        }
        content.addView(text(getString(entry.problem == null ? R.string.routes_help : entry.problem.advice),
                14, theme.muted, false), margins(0, 12, 8));
        if (entry.problem != null) {
            TextView diagnose = button(getString(R.string.check_connection), theme.tint, theme.accent);
            diagnose.setOnClickListener(v -> {
                sheet.dismiss();
                ConnectionCheck.show(this);
            });
            content.addView(diagnose, margins(0, 4, 4));
        }
        sheet.addAction(R.string.close, false, sheet::dismiss);
        String domain = Rules.parseDomain(entry.host);
        if (domain != null && !rules.directSites().contains(domain) && Rules.matchingDomain(rules.domains(), domain) == null) {
            sheet.addAction(R.string.add_site, true, () -> {
                sheet.dismiss();
                rules.addDomain(domain);
                siteFilter = domain;
                showRuleList(true);
            });
        }
        sheet.show();
    }

    private String routeTime(Traffic.Entry entry) {
        return android.text.format.DateFormat.getTimeFormat(this).format(new java.util.Date(entry.wallTime));
    }

    private String size(long bytes) {
        return android.text.format.Formatter.formatShortFileSize(this, bytes);
    }

    private String rate(SessionUsage.Snapshot now, SessionUsage.Snapshot before) {
        return getString(R.string.usage_rate, size(now.perSecond(before, false)), size(now.perSecond(before, true)));
    }

    private void updateUsage() {
        if (tab != ROUTES || Traffic.privateMode) return;
        SessionUsage.Snapshot now = Traffic.usage.snapshot(false);
        if (previousUsage != null && now.time - previousUsage.time < 500 && previousUsage.epoch == now.epoch) return;
        setText(usageLine, getString(R.string.usage_title) + "    " + rate(now, previousUsage));
        previousUsage = now;
    }

    private TextView[] usageCard(LinearLayout row, int icon, int label, int color) {
        LinearLayout card = panel();
        card.setPadding(dp(10), dp(11), dp(9), dp(11));
        TextView title = text(getString(label), 13, color, true);
        buttonIcon(title, icon, color);
        TextView value = text("", 18, theme.text, true);
        TextView total = text("", 13, theme.muted, false);
        card.addView(title, match());
        card.addView(value, margins(0, 8, 4));
        card.addView(total, match());
        LinearLayout.LayoutParams params = weighted();
        if (row.getChildCount() > 0) params.setMarginStart(dp(8));
        row.addView(card, params);
        return new TextView[]{value, total};
    }

    private void showUsage() {
        if (Traffic.privateMode) return;
        VeilSheet sheet = usageSheet = new VeilSheet(this, theme, R.string.usage_title, true);
        LinearLayout body = sheet.body();
        LinearLayout pair = row();
        TextView[] down = usageCard(pair, RouteGlyph.DOWNLOAD, R.string.data_down, theme.positive);
        TextView[] up = usageCard(pair, RouteGlyph.UPLOAD, R.string.data_up, theme.accent);
        body.addView(pair, margins(0, 0, 10));
        body.addView(text(getString(R.string.usage_hint), 13, theme.muted, false), margins(0, 0, 12));
        LinearLayout items = column();
        body.addView(items, match());
        Runnable tick = new Runnable() {
            SessionUsage.Snapshot before = previousUsage;
            public void run() {
                if (!sheet.isShowing() || isDestroyed()) return;
                if (Traffic.privateMode) { sheet.dismiss(); return; }
                SessionUsage.Snapshot now = Traffic.usage.snapshot(true);
                setText(down[0], getString(R.string.data_rate, size(now.perSecond(before, false))));
                setText(up[0], getString(R.string.data_rate, size(now.perSecond(before, true))));
                setText(down[1], getString(R.string.data_total, size(now.down)));
                setText(up[1], getString(R.string.data_total, size(now.up)));
                if (before == null || now.epoch != before.epoch || now.down != before.down ||
                        now.up != before.up || items.getChildCount() == 0) {
                    if (items.getChildCount() != now.apps.size()) items.removeAllViews();
                    if (now.apps.isEmpty()) items.addView(empty(getString(R.string.usage_empty)), match());
                    for (int i = 0; i < now.apps.size(); i++) {
                        SessionUsage.Totals app = now.apps.get(i);
                        String label = "unknown".equals(app.owner) ? getString(R.string.route_unknown_app) : app.label;
                        if (!(items.getChildAt(i) instanceof LinearLayout)) {
                            if (items.getChildAt(i) != null) items.removeViewAt(i);
                            LinearLayout item = panel();
                            item.setPadding(dp(12), dp(10), dp(12), dp(10));
                            item.addView(text("", 15, theme.text, true), match());
                            item.addView(text("", 14, theme.accent, false), margins(0, 4, 0));
                            items.addView(item, margins(0, 0, 6));
                        }
                        LinearLayout item = (LinearLayout)items.getChildAt(i);
                        setText((TextView)item.getChildAt(0), label);
                        setText((TextView)item.getChildAt(1), "↓ " + size(app.down) + "     ↑ " + size(app.up));
                    }
                }
                before = now;
                handler.postDelayed(this, Traffic.powerSaving ? 2_000 : 1_000);
            }
        };
        sheet.addAction(R.string.close, true, sheet::dismiss);
        sheet.setOnDismissListener(d -> {
            handler.removeCallbacks(tick);
            if (usageSheet == sheet) usageSheet = null;
        });
        sheet.show();
        tick.run();
    }

    private void buildTraffic() {
        List<Traffic.Entry> latest = Traffic.latest();
        int controls = Traffic.privateMode ? View.GONE : View.VISIBLE;
        routeTools.setVisibility(controls);
        routeModes.setVisibility(controls);
        usageLine.setVisibility(controls);
        clearRoutes.setEnabled(!latest.isEmpty());
        clearRoutes.setAlpha(latest.isEmpty() ? .45f : 1f);
        routesEmpty.setText(Traffic.privateMode ? R.string.private_empty
                : latest.isEmpty() ? R.string.routes_empty : R.string.no_matches);
        for (int i = 0; i < routeTabs.length; i++) {
            boolean selected = i == routeMode;
            TextView option = routeTabs[i];
            if (option.getBackground() != null && selected == option.isSelected()) continue;
            option.setSelected(selected);
            option.setTextColor(selected ? theme.accent : theme.muted);
            option.setBackground(ripple(selected ? theme.tint : Color.TRANSPARENT, 13));
        }
        String query = routeFilter.trim().toLowerCase(Locale.ROOT);
        latest.removeIf(entry -> !entry.matches(routeMode, query));
        routesAdapter.entries = latest;
        routesAdapter.notifyDataSetChanged();
    }

    private final class RoutesAdapter extends BaseAdapter {
        List<Traffic.Entry> entries = Collections.emptyList();
        @Override public int getCount() { return entries.size(); }
        @Override public Traffic.Entry getItem(int index) { return entries.get(index); }
        @Override public long getItemId(int index) { return index; }
        @Override public View getView(int i, View recycled, ViewGroup parent) {
            Traffic.Entry entry = getItem(i);
            if (recycled != null && recycled.getTag() == entry && i > 0 && i < getCount() - 1) return recycled;
            LinearLayout step = row();
            if (i > 0 && i < getCount() - 1) step.setTag(entry);
            step.addView(routeMarker(i == 0, i == getCount() - 1), new LinearLayout.LayoutParams(dp(20), -1));
            LinearLayout card = panel();
            card.setPadding(dp(11), dp(9), dp(11), dp(9));
            TextView host = text(entry.host, 15, theme.text, true);
            host.setMaxLines(2);
            host.setEllipsize(TextUtils.TruncateAt.END);
            LinearLayout top = row();
            top.addView(host, weighted());
            TextView when = text(routeTime(entry), 11, theme.muted, false);
            when.setPadding(dp(6), 0, 0, 0);
            top.addView(when);
            card.addView(top, match());
            LinearLayout summary = row();
            String appName = entry.owner.equals("unknown") ? getString(R.string.route_unknown_app) : entry.app;
            TextView meta = text(appName, 11, theme.muted, false);
            if (entry.exitIp != null) {
                String prefix = appName + "    ";
                SpannableString details = new SpannableString(prefix + entry.exitIp);
                details.setSpan(new TypefaceSpan("monospace"), prefix.length(), details.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                meta.setText(details);
            }
            LinearLayout.LayoutParams metaSize = weighted();
            metaSize.setMarginEnd(dp(6));
            summary.addView(meta, metaSize);
            TextView badge = chip(routeText(entry), entry.tor ? theme.tint : theme.input, entry.tor ? theme.accent : theme.muted);
            badge.setGravity(Gravity.CENTER);
            badge.setMaxWidth(dp(135));
            summary.addView(badge);
            card.addView(summary, margins(0, 4, 0));
            LinearLayout.LayoutParams cardSize = weighted();
            cardSize.bottomMargin = dp(8);
            step.addView(card, cardSize);
            return step;
        }
    }

    private View routeMarker(boolean first, boolean last) {
        View marker = new View(this) {
            private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);

            @Override protected void onDraw(Canvas canvas) {
                float x = dp(6);
                float y = (getHeight() - dp(8)) * 0.5f;
                paint.setColor(theme.light ? 0xFFB990DD : 0xFF6D508D);
                paint.setStrokeWidth(dp(1));
                canvas.drawLine(x, first ? y : 0, x, last ? y : getHeight(), paint);
                paint.setColor(theme.accent);
                canvas.drawCircle(x, y, dp(4), paint);
                if (!first) {
                    paint.setColor(theme.background);
                    canvas.drawCircle(x, y, dp(3), paint);
                }
            }
        };
        marker.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        return marker;
    }

    private String routeText(Traffic.Entry entry) {
        if (entry.problem != null) return getString(entry.problem.title);
        if (!entry.tor) return getString(R.string.direct);
        if (entry.country != null) {
            return new Locale("", entry.country).getDisplayCountry(AppLanguage.locale(this)) + " · " + entry.country;
        }
        return entry.message == null ? getString(R.string.unknown_country) : UiMessages.display(this, entry.message);
    }

    private void addLatency(LinearLayout lines, String target) {
        TextView label = text(getString(R.string.country_latency_unknown), 12, theme.muted, false);
        latencyLabels.put(target, label);
        lines.addView(label);
    }

    private String latencyText(List<Traffic.Latency> latencies, String target) {
        for (Traffic.Latency sample : latencies) {
            if (Rules.ownsApp(sample.owner, target)) {
                return getString(R.string.tcp_latency, sample.millis);
            }
        }
        return getString(R.string.country_latency_unknown);
    }

    private void sync() {
        updateUsage();
        if (tab == SETTINGS) syncUpdate();
        String current = Traffic.status;
        boolean running = Traffic.running;
        boolean tunnelReady = running && Traffic.capturing;
        boolean ready = tunnelReady && current.startsWith("Tor подключён");
        if (running) connectionPreviewUntil = 0;
        boolean active = running || SystemClock.uptimeMillis() < connectionPreviewUntil;
        homeBackdrop.setConnectionState(active, ready);
        homeLogo.setConnectionState(active, ready);
        homeRouteDiagram.setConnectionState(active, tunnelReady, ready);
        boolean failed = RouteVpn.captureFailed();
        String badge = failed ? getString(R.string.capture_failure)
                : ready ? getString(R.string.tor_online) : active ? getString(R.string.tor_connecting) : getString(R.string.vpn_off);
        setText(statusTag, badge);
        int details = current.indexOf(" · ");
        String detail = ready ? details < 0 ? "" : current.substring(details + 3) : current;
        if ("Отключено".equals(detail)) detail = "";
        String description = UiMessages.display(this, detail);
        if (ready && Traffic.onlineSince > 0) {
            long seconds = Math.max(0L, SystemClock.elapsedRealtime() - Traffic.onlineSince) / 1000;
            description += "  ·  " + DateUtils.formatElapsedTime(seconds);
        }
        setText(status, description);
        boolean finishing = ready && SystemClock.elapsedRealtime() - Traffic.onlineSince < 650;
        progress.update(current, tab == HOME && active && !failed && (!ready || finishing), !Traffic.powerSaving);
        status.setVisibility(detail.isEmpty() || progress.getVisibility() == View.VISIBLE ? View.INVISIBLE : View.VISIBLE);
        if (refreshNode != null) refreshNode.run();
        String primaryLabel = running ? getString(R.string.vpn_disconnect) : getString(R.string.connect_tor);
        if (!TextUtils.equals(primaryLabel, action.getContentDescription())) {
            action.setContentDescription(primaryLabel);
            action.setText(running ? R.string.disconnect : R.string.home_connect);
            action.setTextColor(running && theme.light ? 0xFF1A0939 : Color.WHITE);
            int[] colors = running
                    ? (theme.light ? new int[]{0x50A278F5, 0x25B384F6} : new int[]{0xA04A2B72, 0xA022173B})
                    : new int[]{0xFF8844FC, 0xFF5115C9};
            GradientDrawable fill = new GradientDrawable(GradientDrawable.Orientation.TL_BR, colors);
            fill.setCornerRadius(dp(28));
            fill.setStroke(dp(1), theme.light ? 0xFF8A49F5 : 0xFFAA74F1);
            action.setBackground(new RippleDrawable(ColorStateList.valueOf(0x38E5CCFF), fill, shape(Color.WHITE, 28)));
        }
        int revision = Traffic.revision();
        boolean stateChanged = wasRunning != running || wasReady != ready || wasCapturing != tunnelReady;
        if (shownTraffic != revision || stateChanged) {
            if (stateChanged) updateConfigSummary();
            shownTraffic = revision;
            wasRunning = running;
            wasCapturing = tunnelReady;
            wasReady = ready;
            if (tab == RULES && siteRules) {
                if (stateChanged) buildSites();
                else updateSiteConnections();
            }
            if (showingApps()) populateApps();
            if (tab == ROUTES) buildTraffic();
        }
        boolean applying = RouteVpn.applyingRules();
        boolean canApply = (tunnelReady || failed) && !applying;
        quickActions.setVisibility(running ? View.VISIBLE : View.GONE);
        retry.setVisibility(!pendingRules && (Traffic.canReconnect || failed) ? View.VISIBLE : View.GONE);
        retry.setEnabled(!applying);
        setText(retry, getString(failed ? R.string.restart_vpn : R.string.retry_tor));
        applyHome.setVisibility(pendingRules ? View.VISIBLE : View.GONE);
        applyHome.setEnabled(canApply);
        setText(applyHome, getString(applying ? R.string.applying : R.string.apply_rules));
        if (pendingBar != null) {
            applyChanges.setEnabled(canApply);
            setText(applyChanges, getString(applying ? R.string.applying : R.string.apply_now));
        }
        if (!latencyLabels.isEmpty()) {
            List<Traffic.Latency> latencies = ready ? Traffic.latestLatencies() : Collections.emptyList();
            Map<String, Long> times = new HashMap<>();
            for (Traffic.Latency sample : latencies) {
                if (listedDirect.contains(sample.host)) continue;
                String domain = Rules.matchingDomain(listedDomains, sample.host);
                if (domain != null) times.putIfAbsent(domain, sample.millis);
            }
            latencyLabels.forEach((target, label) -> setText(label, times.containsKey(target)
                    ? getString(R.string.tcp_latency, times.get(target)) : getString(R.string.country_latency_unknown)));
        }
        updateAppLatencies();
    }

    private void updateConfigSummary() {
        pendingRules = RouteVpn.hasPendingRules(rules);
        if (pendingBar == null) return;
        int appCount = Collections.frequency(rules.appModes(installedBrowsers).values(), Rules.ALL);
        int domainsCount = rules.domains().size() + rules.directSites().size();
        ((RuleTabs) ruleNav.getChildAt(0)).setCounts(appCount, domainsCount);
        pendingBar.setVisibility(pendingRules ? View.VISIBLE : View.GONE);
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

    @Override public Object onRetainNonConfigurationInstance() {
        return pendingExport;
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == ALLOW_INSTALL) {
            if (getPackageManager().canRequestPackageInstalls()) installUpdate();
            else toast(getString(R.string.allow_install));
            return;
        }
        if (requestCode == EXPORT_SETTINGS) {
            byte[] bytes = pendingExport;
            pendingExport = null;
            if (resultCode == RESULT_OK && data != null && data.getData() != null && bytes != null) {
                exportSettings(data.getData(), bytes);
            } else {
                if (bytes != null) java.util.Arrays.fill(bytes, (byte) 0);
                if (resultCode == RESULT_OK) toast(getString(R.string.backup_failed));
            }
            return;
        }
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
            if (requestCode == IMPORT_SETTINGS) importSettings(data.getData());
        }
    }

    private CheckBox option(int label) {
        CheckBox box = new CheckBox(this);
        box.setMinHeight(dp(48));
        box.setText(label);
        box.setTextSize(15);
        box.setTextColor(theme.text);
        box.setButtonTintList(ColorStateList.valueOf(theme.accent));
        return box;
    }

    private EditText backupPassword(int hint) {
        EditText field = input(getString(hint));
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setSaveEnabled(false);
        field.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        field.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        field.setMinimumHeight(dp(48));
        return field;
    }

    private void backupDialog(byte[] encryptedFile) {
        if (isFinishing() || isDestroyed()) return;
        boolean saving = encryptedFile == null;
        VeilSheet dialog = new VeilSheet(this, theme, saving ? R.string.save_backup : R.string.unlock_copy, true);
        dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout content = dialog.body();
        CheckBox encrypt = option(R.string.encrypt_copy);
        encrypt.setChecked(true);
        CheckBox profiles = option(R.string.include_profiles);
        TextView note = text("", 14, theme.muted, false);
        if (saving) {
            content.addView(encrypt, match());
            content.addView(profiles, match());
        }
        content.addView(note, margins(0, 4, 10));
        EditText password = backupPassword(R.string.copy_password);
        EditText repeat = backupPassword(R.string.repeat_password);
        content.addView(password, margins(0, 3, 6));
        if (saving) content.addView(repeat, margins(0, 3, 6));
        Runnable refreshOptions = () -> {
            boolean protect = encrypt.isChecked();
            password.setVisibility(protect ? View.VISIBLE : View.GONE);
            repeat.setVisibility(protect ? View.VISIBLE : View.GONE);
            profiles.setEnabled(protect);
            profiles.setAlpha(protect ? 1f : .45f);
            if (!protect) {
                profiles.setChecked(false);
                password.getText().clear();
                repeat.getText().clear();
            }
            note.setText(!saving ? R.string.unlock_hint : protect ? R.string.password_hint : R.string.plain_hint);
        };
        refreshOptions.run();
        encrypt.setOnCheckedChangeListener((v, checked) -> refreshOptions.run());
        TextView error = text("", 14, theme.light ? 0xFF8A2648 : 0xFFFFA8BE, false);
        error.setVisibility(View.GONE);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        content.addView(error, margins(0, 6, 0));
        dialog.addAction(R.string.cancel, false, dialog::dismiss);
        int label = saving ? R.string.save : R.string.unlock_copy;
        Button submit = dialog.addAction(label, true, null);
        submit.setOnClickListener(v -> {
            boolean protect = encrypt.isChecked();
            if (protect && password.length() < (saving ? BackupFile.MIN_PASSWORD : 1)) {
                password.setError(getString(saving ? R.string.password_short : R.string.copy_password));
                password.requestFocus();
                return;
            }
            if (protect && saving && !TextUtils.equals(password.getText(), repeat.getText())) {
                repeat.setError(getString(R.string.password_mismatch));
                repeat.requestFocus();
                return;
            }
            boolean include = profiles.isChecked();
            char[] secret = protect ? new char[password.length()] : null;
            if (secret != null) password.getText().getChars(0, secret.length, secret, 0);
            submit.setEnabled(false);
            submit.setText(R.string.copy_busy);
            error.setVisibility(View.GONE);
            encrypt.setEnabled(false);
            profiles.setEnabled(false);
            password.setEnabled(false);
            repeat.setEnabled(false);
            new Thread(() -> {
                try {
                    byte[] output = saving ? BackupFile.save(rules.snapshot(), include, secret) : null;
                    SettingsBackup backup = saving ? null : BackupFile.unlock(encryptedFile, secret);
                    runOnUiThread(() -> {
                        if (!dialog.isShowing() || isDestroyed() || isFinishing()) return;
                        dialog.dismiss();
                        if (saving) {
                            pendingExport = output;
                            openBackupPicker(true);
                        } else confirmImport(backup);
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        if (!dialog.isShowing() || isDestroyed() || isFinishing()) return;
                        submit.setEnabled(true);
                        submit.setText(label);
                        encrypt.setEnabled(true);
                        profiles.setEnabled(protect);
                        password.setEnabled(true);
                        repeat.setEnabled(true);
                        error.setText(saving ? R.string.backup_failed : R.string.unlock_failed);
                        error.setVisibility(View.VISIBLE);
                        password.selectAll();
                    });
                } finally {
                    if (secret != null) java.util.Arrays.fill(secret, '\0');
                }
            }, "veil-backup").start();
        });
        dialog.setOnDismissListener(d -> {
            password.getText().clear();
            repeat.getText().clear();
        });
        dialog.show();
    }

    private void openBackupPicker(boolean save) {
        if (!save && locked()) return;
        Intent picker = new Intent(save ? Intent.ACTION_CREATE_DOCUMENT : Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE).setType("application/json");
        if (save) {
            boolean encrypted = BackupFile.encrypted(pendingExport);
            if (encrypted) picker.setType("application/octet-stream");
            picker.putExtra(Intent.EXTRA_TITLE, encrypted ? "Veil-settings.veil" : "Veil-rules.json");
        } else {
            picker.setType("*/*");
        }
        try {
            startActivityForResult(picker, save ? EXPORT_SETTINGS : IMPORT_SETTINGS);
        } catch (android.content.ActivityNotFoundException e) {
            pendingExport = null;
            toast(getString(R.string.no_file_app));
        }
    }

    private void exportSettings(Uri file, byte[] snapshot) {
        new Thread(() -> {
            try {
                try (OutputStream output = getContentResolver().openOutputStream(file, "wt")) {
                    if (output == null) throw new IOException("Не удалось открыть файл");
                    output.write(snapshot);
                }
            } catch (Exception e) {
                runOnUiThread(() -> toast(getString(R.string.backup_failed)));
                return;
            } finally {
                java.util.Arrays.fill(snapshot, (byte) 0);
            }
            runOnUiThread(() -> toast(getString(R.string.backup_saved)));
        }, "routes-export").start();
    }

    private void importSettings(Uri file) {
        if (locked()) return;
        new Thread(() -> {
            try (InputStream input = getContentResolver().openInputStream(file)) {
                if (input == null) throw new IOException("Файл недоступен");
                byte[] bytes = SettingsBackup.readFile(input);
                if (BackupFile.encrypted(bytes)) {
                    runOnUiThread(() -> backupDialog(bytes));
                } else {
                    try {
                        SettingsBackup backup = SettingsBackup.parse(bytes);
                        runOnUiThread(() -> confirmImport(backup));
                    } finally {
                        java.util.Arrays.fill(bytes, (byte) 0);
                    }
                }
            } catch (Exception e) {
                runOnUiThread(() -> toast(getString(R.string.backup_read_failed)));
            }
        }, "routes-import").start();
    }

    private String directWarning(SettingsBackup backup) {
        return backup.directSites.isEmpty() ? "" : "\n\n" + getString(R.string.direct_hint)
                + "\n" + String.join(", ", backup.directSites);
    }

    private void confirmImport(SettingsBackup backup) {
        if (isFinishing() || isDestroyed() || locked()) return;
        new AlertDialog.Builder(this).setTitle(getString(R.string.restore_settings))
                .setMessage(getString(R.string.restore_confirm, backup.apps.size(), backup.sites.size() + backup.directSites.size())
                        + directWarning(backup)
                        + "\n\n" + getString(backup.bridges == null ? R.string.preserve_profiles : R.string.replace_profiles))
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
        sync();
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
        settingsRow(RouteGlyph.LANGUAGE, R.string.app_language, text(language, 13, theme.muted, false), this::chooseLanguage);
        String appearance = getString(VeilTheme.selection(this) == VeilTheme.SYSTEM
                ? R.string.language_system : theme.light ? R.string.theme_veil : R.string.theme_dusk);
        settingsRow(RouteGlyph.SETTINGS, R.string.app_theme, text(appearance, 13, theme.muted, false), this::chooseAppearance);
        modeRow(RouteGlyph.PULSE, R.string.power_mode, R.string.power_note, Traffic.powerSaving, enabled -> {
            rules.setPowerSaving(enabled);
            setHomeMotion(!enabled);
        });
        modeRow(RouteGlyph.SHIELD, R.string.private_mode, R.string.private_note, Traffic.privateMode, enabled -> {
            rules.setPrivate(enabled);
            if (enabled) {
                routeFilter = "";
                ((EditText)routeTools.getChildAt(0)).setText("");
                routeMode = 0;
                previousUsage = null;
            }
            buildTraffic();
            RouteVpn.refreshLabels();
            sync();
        });

        settingsSection(getString(R.string.connection));
        settingsRow(RouteGlyph.RULES, R.string.local_profiles, null, this::profiles);
        bridgeDescription = text(bridgeSummary(), 13, theme.muted, false);
        settingsRow(RouteGlyph.BRIDGE, R.string.bridges_and_method, bridgeDescription, this::settings);

        settingsSection(getString(R.string.diagnostics));
        settingsRow(RouteGlyph.PULSE, R.string.check_connection, null, () -> ConnectionCheck.show(this));
        settingsRow(RouteGlyph.LOG, R.string.logs, null, () -> {
            if (Traffic.privateMode) toast(getString(R.string.private_empty));
            else Diagnostics.show(this);
        });

        settingsSection(getString(R.string.rules_and_shortcuts));
        settingsRow(RouteGlyph.DOWNLOAD, R.string.save_backup, null, () -> backupDialog(null));
        settingsRow(RouteGlyph.UPLOAD, R.string.load_backup, null, () -> openBackupPicker(false));
        settingsRow(RouteGlyph.GRID, R.string.add_quick_tile, null, this::addQuickTile);
        settingsRow(RouteGlyph.HOME, R.string.widget_title, null, this::widgetPreview);
        settingsRow(RouteGlyph.COUNTRY, R.string.open_tor_browser, null, () -> openTorBrowser(true));

        settingsSection(getString(R.string.veil_name));
        settingsRow(RouteGlyph.INFO, R.string.about_veil, text(ReleaseCheck.version(this), 13, theme.muted, false), this::about);
        updateBanner = column();
        updateBanner.setVisibility(View.GONE);
        updateBanner.setBackground(shape(theme.tint, 15));
        updateBanner.setPadding(dp(10), dp(8), dp(10), dp(6));
        downloadButton = button("", theme.primary, theme.onPrimary);
        buttonIcon(downloadButton, RouteGlyph.DOWNLOAD, theme.onPrimary);
        downloadButton.setOnClickListener(v -> downloadUpdate());
        updateBanner.addView(downloadButton, match());
        updateDetail = text("", 13, theme.muted, false);
        updateBanner.addView(updateDetail, margins(0, 6, 0));
        TextView notes = button(getString(R.string.release_notes), Color.TRANSPARENT, theme.accent);
        notes.setOnClickListener(v -> {
            if (update != null) showNotes(update.version, update.notes);
        });
        updateBanner.addView(notes, match());
        settingsCard.addView(updateBanner, 0, match());
        if (!checkingRelease && SystemClock.elapsedRealtime() >= nextReleaseCheck) checkReleases(null);
        settingsRow(RouteGlyph.SEND, R.string.telegram_channel, text("@GimmieFiljy", 13, theme.muted, false),
                () -> openLink("https://t.me/GimmieFiljy"));
        settingsRow(RouteGlyph.COPY_OPEN, R.string.author_socials, text("Gi2Link", 13, theme.muted, false),
                () -> openLink("https://gi2mie.github.io/Gi2Link"));
    }

    private interface ProfileTask { SettingsBackup run() throws Exception; }

    private void profileTask(VeilSheet sheet, ProfileTask task, Consumer<SettingsBackup> complete) {
        if (!sheet.isShowing()) return;
        sheet.dismiss();
        new Thread(() -> {
            try {
                SettingsBackup result = task.run();
                runOnUiThread(() -> {
                    if (!isDestroyed() && !isFinishing()) complete.accept(result);
                });
            } catch (Exception e) {
                runOnUiThread(() -> toast(getString(R.string.profile_failed)));
            }
        }, "veil-profiles").start();
    }

    private VeilSheet protectedSheet(int title) {
        VeilSheet sheet = new VeilSheet(this, theme, title, true);
        sheet.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        return sheet;
    }

    private void profiles() {
        LocalProfiles store = new LocalProfiles(this);
        VeilSheet sheet = protectedSheet(R.string.local_profiles);
        LinearLayout content = sheet.body();
        content.addView(text(getString(R.string.profile_hint), 14, theme.muted, false), margins(0, 0, 10));
        Set<String> names = store.names();
        for (String name : names) {
            LinearLayout actions = row();
            actions.setBackground(surface(theme.card, 14));
            actions.addView(settingsItem(RouteGlyph.RULES, name, null, () ->
                    profileTask(sheet, () -> store.read(name), data -> useProfile(name, data))), weighted());
            actions.addView(ruleIconAction(RouteGlyph.DELETE, getString(R.string.profile_delete) + " · " + name, () -> {
                VeilSheet confirm = protectedSheet(R.string.profile_delete);
                confirm.body().addView(text(name, 17, theme.text, true));
                confirm.addAction(R.string.cancel, false, confirm::dismiss);
                confirm.addAction(R.string.profile_delete, true, () -> {
                    sheet.dismiss();
                    profileTask(confirm, () -> { store.delete(name); return null; }, unused -> profiles());
                });
                confirm.show();
            }));
            content.addView(actions, margins(0, 0, 6));
        }
        EditText input = input(getString(R.string.profile_name));
        input.setSingleLine(true);
        input.setSaveEnabled(false);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        content.addView(input, margins(0, 8, 0));
        sheet.addAction(R.string.close, false, sheet::dismiss);
        sheet.addAction(R.string.profile_save, true, () -> {
            String name = input.getText().toString().trim();
            if (!LocalProfiles.valid(name)) {
                input.setError(getString(R.string.profile_name_error));
                return;
            }
            SettingsBackup copy = rules.snapshot();
            Runnable save = () -> profileTask(sheet, () -> {
                store.save(name, copy);
                return copy;
            }, saved -> profiles());
            if (names.contains(name)) {
                VeilSheet confirm = protectedSheet(R.string.profile_overwrite);
                confirm.body().addView(text(name, 17, theme.text, true));
                confirm.addAction(R.string.cancel, false, confirm::dismiss);
                confirm.addAction(R.string.save, true, () -> { confirm.dismiss(); save.run(); });
                confirm.show();
            } else save.run();
        });
        sheet.show();
    }

    private void useProfile(String name, SettingsBackup data) {
        VeilSheet confirm = protectedSheet(R.string.profile_apply);
        LinearLayout content = confirm.body();
        content.addView(text(name, 18, theme.text, true), match());
        content.addView(text(getString(R.string.profile_summary, data.apps.size(), data.sites.size() + data.directSites.size(),
                getString(BridgeProfile.LABELS[data.bridges.mode])) + directWarning(data), 15, theme.accent, true), margins(0, 6, 12));
        content.addView(text(getString(R.string.profile_warning), 14, theme.muted, false), match());
        confirm.addAction(R.string.cancel, false, confirm::dismiss);
        confirm.addAction(R.string.apply_now, true, () -> {
            if (RouteVpn.applyingRules() || Traffic.running && !Traffic.capturing) {
                toast(getString(R.string.profile_wait));
                return;
            }
            if (Traffic.running && data.sites.isEmpty() && !data.apps.containsValue(Rules.ALL)) {
                toast(getString(R.string.keep_rule));
                return;
            }
            try {
                rules.applyLocalProfile(data);
                if (Traffic.running) {
                    if (RouteVpn.hasPendingRules(rules)) applyRules();
                    else startService(new Intent(this, RouteVpn.class).setAction(RouteVpn.RECONNECT));
                }
                confirm.dismiss();
                showTab(tab);
                toast(getString(R.string.profile_loaded));
            } catch (org.json.JSONException e) {
                toast(getString(R.string.profile_failed));
            }
        });
        confirm.show();
    }

    private void modeRow(int icon, int title, int hint, boolean checked, Consumer<Boolean> change) {
        settingsRow(icon, title, text(getString(hint), 12, theme.muted, false), () -> {});
        LinearLayout item = (LinearLayout)settingsCard.getChildAt(settingsCard.getChildCount() - 1);
        item.removeViewAt(item.getChildCount() - 1);
        Switch control = new Switch(this);
        control.setContentDescription(getString(title));
        control.setChecked(checked);
        control.setOnCheckedChangeListener((v, value) -> change.accept(value));
        LinearLayout.LayoutParams toggle = new LinearLayout.LayoutParams(-2, -2);
        toggle.setMarginStart(dp(8));
        item.addView(control, toggle);
        item.setOnClickListener(v -> control.toggle());
    }

    private void about() {
        VeilSheet sheet = new VeilSheet(this, theme, R.string.about_veil, true);
        LinearLayout layout = sheet.body();
        LinearLayout header = row();
        ImageView mark = new ImageView(this);
        mark.setImageDrawable(new VeilMark(this, theme.light));
        header.addView(mark, new LinearLayout.LayoutParams(dp(72), dp(58)));
        LinearLayout identity = column();
        identity.setPadding(dp(15), 0, 0, 0);
        identity.addView(text(getString(R.string.veil_name), 24, theme.text, true));
        identity.addView(text(ReleaseCheck.version(this), 14, theme.accent, false));
        header.addView(identity, weighted());
        layout.addView(header, margins(0, 0, 12));
        LinearLayout links = panel();
        links.setPadding(dp(2), dp(3), dp(2), dp(3));
        links.addView(settingsItem(RouteGlyph.CLIPBOARD, getString(R.string.release_notes), null, this::changeLog));
        links.addView(settingsItem(RouteGlyph.LINK, getString(R.string.github_releases), null,
                () -> openLink(ReleaseCheck.PAGE)));
        links.addView(settingsItem(RouteGlyph.SCALES, getString(R.string.legal_title), null, this::legalInfo));
        layout.addView(links, match());
        TextView result = text("", 15, theme.accent, true);
        result.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        result.setVisibility(View.GONE);
        layout.addView(result, margins(0, 14, 0));
        boolean viaTor = Traffic.running;
        TextView note = text(getString(viaTor ? R.string.about_tor : R.string.about_direct),
                13, theme.muted, false);
        layout.addView(note, margins(0, 14, 4));
        sheet.addAction(R.string.close, false, sheet::dismiss);
        Button check = sheet.addAction(R.string.update_check, true, null);
        check.setOnClickListener(v -> {
            result.setVisibility(View.VISIBLE);
            if (Traffic.running != viaTor) {
                result.setText(R.string.update_changed);
                return;
            }
            if (viaTor && (!Traffic.capturing || Traffic.onlineSince == 0)) {
                result.setText(R.string.update_wait);
                return;
            }
            result.setText(R.string.update_checking);
            check.setEnabled(false);
            checkReleases(message -> {
                if (!sheet.isShowing()) return;
                result.setText(message);
                check.setEnabled(true);
            });
        });
        sheet.show();
    }

    private void checkReleases(Consumer<String> result) {
        boolean viaTor = Traffic.running;
        if (checkingRelease) {
            if (result != null) releaseCallbacks.add(result);
            return;
        }
        if (viaTor && (!Traffic.capturing || Traffic.onlineSince == 0)) {
            if (result != null) result.accept(getString(R.string.update_wait));
            return;
        }
        if (result != null) releaseCallbacks.add(result);
        checkingRelease = true;
        String version = ReleaseCheck.installed(this).versionName;
        boolean tests = getPackageName().endsWith(".test") || getPackageName().endsWith(".qa");
        new Thread(() -> {
            try {
                String response = ReleaseCheck.releases(viaTor);
                ReleaseCheck latest = ReleaseCheck.latest(response, version, tests);
                String notes = ReleaseCheck.installedNotes(response, version, viaTor);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    installedNotes = notes;
                    update = latest != null && latest.newer && latest.apkName != null ? latest : null;
                    String message = latest == null ? getString(R.string.update_empty) :
                            getString(latest.newer ? R.string.update_available : R.string.update_current, latest.version)
                                    + (latest.preview ? " · " + getString(R.string.update_preview) : "");
                    finishCheck(message);
                });
            } catch (IOException | org.json.JSONException | RuntimeException e) {
                runOnUiThread(() -> finishCheck(getString(e instanceof ReleaseCheck.Limited
                        ? R.string.update_limited : R.string.update_error)));
            }
        }, "veil-releases").start();
    }

    private void finishCheck(String message) {
        checkingRelease = false;
        nextReleaseCheck = SystemClock.elapsedRealtime() + 300_000;
        if (isDestroyed()) return;
        if (tab == SETTINGS) syncUpdate();
        for (Consumer<String> callback : releaseCallbacks) callback.accept(message);
        releaseCallbacks.clear();
    }

    private void syncUpdate() {
        if (updateBanner == null) return;
        if (!checkingRelease && nextReleaseCheck == 0 && Traffic.running && Traffic.capturing && Traffic.onlineSince != 0)
            checkReleases(null);
        updateBanner.setVisibility(update == null ? View.GONE : View.VISIBLE);
        if (update == null) return;
        UpdateDownload job = UpdateDownload.current;
        if (job != null && !job.release.version.equals(update.version)) job = null;
        boolean ready = job != null && job.ready && UpdateProvider.file(this).isFile();
        boolean busy = job != null && !job.ready && job.error == 0;
        downloadButton.setEnabled(!busy);
        setText(downloadButton, busy ? getString(R.string.download_progress, job.percent)
                : getString(ready ? R.string.install_update : R.string.download_update, update.version));
        setText(updateDetail, getString(job != null && job.error != 0 ? job.error :
                ready ? R.string.allow_install : Traffic.running ? R.string.about_tor : R.string.about_direct));
        if (ready && !job.prompted && resumed && hasWindowFocus()) {
            job.prompted = true;
            installUpdate();
        }
    }

    private void downloadUpdate() {
        if (update == null) return;
        UpdateDownload job = UpdateDownload.current;
        if (job != null && job.ready && job.release.version.equals(update.version) && UpdateProvider.file(this).isFile()) {
            installUpdate();
            return;
        }
        if (Traffic.running && (!Traffic.capturing || Traffic.onlineSince == 0)) {
            toast(getString(R.string.update_wait));
            return;
        }
        UpdateDownload.start(this, update);
        syncUpdate();
    }

    private void installUpdate() {
        UpdateDownload job = UpdateDownload.current;
        if (job == null || !job.ready || !UpdateProvider.file(this).isFile()) return;
        try {
            if (!getPackageManager().canRequestPackageInstalls()) {
                startActivityForResult(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())), ALLOW_INSTALL);
                return;
            }
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(UpdateProvider.uri(this), UpdateProvider.TYPE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (ActivityNotFoundException | SecurityException e) {
            toast(getString(R.string.install_failed));
        }
    }

    private void legalInfo() {
        VeilSheet sheet = new VeilSheet(this, theme, R.string.legal_title, true);
        LinearLayout body = sheet.body();
        TextView intro = text("", 16, theme.text, false);
        SpannableString statement = new SpannableString(getString(R.string.legal_intro));
        String mark = "Tor™";
        int index = statement.toString().indexOf(mark);
        if (index >= 0) {
            statement.setSpan(new android.text.style.ClickableSpan() {
                @Override public void onClick(View view) { openLink("https://www.torproject.org/"); }
            }, index, index + mark.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        }
        intro.setText(statement);
        intro.setLinkTextColor(theme.accent);
        intro.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        intro.setLineSpacing(dp(3), 1);
        body.addView(intro, match());
        for (int id : new int[]{R.string.legal_independent, R.string.legal_trademark}) {
            TextView paragraph = text(getString(id), 15, theme.text, false);
            paragraph.setLineSpacing(dp(3), 1);
            body.addView(paragraph, margins(0, 12, 0));
        }
        LinearLayout link = panel();
        link.setPadding(dp(2), dp(3), dp(2), dp(3));
        link.addView(settingsItem(RouteGlyph.LOG, getString(R.string.legal_licenses), null, this::licenses));
        body.addView(link, margins(0, 18, 4));
        sheet.addAction(R.string.close, true, sheet::dismiss);
        sheet.show();
    }

    private void licenses() {
        List<NoticeCatalog.Entry> all;
        try {
            all = NoticeCatalog.entries(getAssets());
        } catch (IOException e) {
            toast(getString(R.string.licenses_failed));
            return;
        }
        VeilSheet sheet = new VeilSheet(this, theme, R.string.licenses_title, false);
        List<NoticeCatalog.Entry> visible = new ArrayList<>(all);
        ListView list = new ListView(this);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        TextView noResults = empty(getString(R.string.no_matches));
        noResults.setVisibility(View.GONE);
        BaseAdapter adapter = new BaseAdapter() {
            @Override public int getCount() { return visible.size(); }
            @Override public NoticeCatalog.Entry getItem(int position) { return visible.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                NoticeCatalog.Entry entry = getItem(position);
                return settingsItem(RouteGlyph.LOG, entry.title, text(entry.detail, 13, theme.muted, false),
                        () -> licenseText(entry));
            }
        };
        list.setAdapter(adapter);
        EditText search = searchField(R.string.licenses_search, "", value -> {
            visible.clear();
            for (NoticeCatalog.Entry entry : all) if (entry.matches(value)) visible.add(entry);
            adapter.notifyDataSetChanged();
            list.setSelection(0);
            noResults.setVisibility(visible.isEmpty() ? View.VISIBLE : View.GONE);
        });
        sheet.body().addView(search, margins(0, 0, 8));
        sheet.body().addView(noResults, match());
        sheet.body().addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        sheet.addAction(R.string.legal_back, true, sheet::dismiss);
        sheet.show();
    }

    private void licenseText(NoticeCatalog.Entry entry) {
        VeilSheet sheet = new VeilSheet(this, theme, R.string.licenses_title, false);
        TextView name = text(entry.title, 17, theme.accent, true);
        name.setAccessibilityHeading(true);
        sheet.body().addView(name, match());
        sheet.body().addView(text(entry.detail, 13, theme.muted, false), margins(0, 3, 12));
        ListView content = new ListView(this);
        content.setDivider(null);
        content.setSelector(android.R.color.transparent);
        sheet.body().addView(content, new LinearLayout.LayoutParams(-1, 0, 1));
        sheet.addAction(R.string.legal_back, true, sheet::dismiss);
        sheet.show();
        new Thread(() -> {
            List<String> parts;
            try {
                parts = entry.read(getAssets());
            } catch (IOException e) {
                parts = Collections.singletonList(getString(R.string.licenses_failed));
            }
            List<String> blocks = parts;
            runOnUiThread(() -> {
                if (isDestroyed() || !sheet.isShowing()) return;
                content.setAdapter(new BaseAdapter() {
                    @Override public int getCount() { return blocks.size(); }
                    @Override public String getItem(int position) { return blocks.get(position); }
                    @Override public long getItemId(int position) { return position; }
                    @Override public boolean areAllItemsEnabled() { return false; }
                    @Override public boolean isEnabled(int position) { return false; }
                    @Override public View getView(int position, View recycled, ViewGroup parent) {
                        TextView label = recycled instanceof TextView ? (TextView) recycled
                                : text("", 14, theme.text, false);
                        label.setTextDirection(View.TEXT_DIRECTION_LTR);
                        label.setLineSpacing(dp(2), 1);
                        label.setTextIsSelectable(true);
                        label.setText(getItem(position));
                        return label;
                    }
                });
            });
        }, "veil-license").start();
    }

    private void changeLog() {
        String notes = installedNotes;
        if (notes.isEmpty()) {
            try (java.io.BufferedReader input = new java.io.BufferedReader(
                    new java.io.InputStreamReader(getAssets().open("CHANGELOG.md"), java.nio.charset.StandardCharsets.UTF_8))) {
                StringBuilder bundled = new StringBuilder();
                for (String line; (line = input.readLine()) != null;) bundled.append(line).append('\n');
                notes = bundled.toString();
            } catch (IOException ignored) {}
        }
        String version = ReleaseCheck.version(this);
        VeilSheet sheet = showNotes(version, notes);
        if (checkingRelease) releaseCallbacks.add(ignored -> {
            if (sheet.isShowing() && !installedNotes.isEmpty()) renderNotes(sheet.body(), version, installedNotes);
        });
    }

    private VeilSheet showNotes(String version, String notes) {
        VeilSheet sheet = new VeilSheet(this, theme, R.string.release_notes, true);
        renderNotes(sheet.body(), version, notes);
        sheet.addAction(R.string.close, true, sheet::dismiss);
        sheet.show();
        return sheet;
    }

    private void renderNotes(LinearLayout content, String version, String notes) {
        content.removeAllViews();
        content.addView(text(version, 14, theme.muted, false), match());
        if (notes.isEmpty()) content.addView(text(getString(R.string.notes_failed), 15, theme.muted, false));
        for (String line : notes.split("\\r?\\n")) {
            if (line.trim().isEmpty() || line.startsWith("# Veil ")) continue;
            boolean heading = line.startsWith("#");
            String value = line.replaceFirst("^#+ ", "").replaceFirst("^- ", "• ").replace("\u0060", "");
            TextView label = text(value, heading ? 17 : 14, heading ? theme.accent : theme.text, heading);
            label.setAccessibilityHeading(heading);
            label.setLineSpacing(dp(2), 1);
            content.addView(label, margins(0, heading ? 13 : 4, 6));
        }
    }

    private void chooseAppearance() {
        String[] choices = {getString(R.string.language_system), getString(R.string.theme_veil), getString(R.string.theme_dusk)};
        showPreferencePicker(R.string.app_theme, choices, VeilTheme.selection(this), selected -> {
            if (selected == VeilTheme.selection(this)) return;
            VeilTheme.save(this, selected);
            recreate();
        });
    }

    private void chooseLanguage() {
        showPreferencePicker(R.string.app_language, AppLanguage.labels(this), AppLanguage.selection(this),
                selected -> AppLanguage.select(this, selected));
    }

    private void showPreferencePicker(int title, String[] choices, int selected,
                                      java.util.function.IntConsumer onSelected) {
        VeilSheet sheet = new VeilSheet(this, theme, title, true);
        for (int i = 0; i < choices.length; i++) {
            int index = i;
            RadioButton option = radioOption(choices[i], true);
            option.setChecked(i == selected);
            option.setOnClickListener(view -> {
                sheet.dismiss();
                onSelected.accept(index);
            });
            sheet.body().addView(option, margins(0, 0, 7));
        }
        sheet.addAction(R.string.cancel, false, sheet::dismiss);
        sheet.show();
    }

    private void openLink(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (ActivityNotFoundException e) {
            toast(getString(R.string.no_link_handler));
        }
    }

    private void settingsSection(String title) {
        TextView heading = text(title, 13, theme.accent, true);
        heading.setAccessibilityHeading(true);
        body.addView(heading, margins(0, 12, 6));
        settingsCard = column();
        settingsCard.setBackground(surface(theme.card, 17));
        settingsCard.setClipToOutline(true);
        body.addView(settingsCard, match());
    }

    private void settingsRow(int symbol, int title, TextView detail, Runnable open) {
        if (settingsCard.getChildCount() > 0) {
            LinearLayout.LayoutParams dividerSize = new LinearLayout.LayoutParams(-1, dp(1));
            dividerSize.setMarginStart(dp(50));
            dividerSize.setMarginEnd(dp(13));
            settingsCard.addView(divider(), dividerSize);
        }
        settingsCard.addView(settingsItem(symbol, getString(title), detail, open), match());
    }

    private LinearLayout settingsItem(int symbol, String title, TextView detail, Runnable open) {
        LinearLayout item = row();
        item.setMinimumHeight(dp(52));
        item.setPadding(dp(10), dp(8), dp(10), dp(8));
        ImageView icon = new ImageView(this);
        icon.setImageDrawable(new RouteGlyph(symbol, theme.accent, dp(17)));
        icon.setScaleType(ImageView.ScaleType.CENTER);
        icon.setBackground(shape(theme.tint, 10));
        icon.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        LinearLayout.LayoutParams iconSize = new LinearLayout.LayoutParams(dp(32), dp(32));
        iconSize.setMarginEnd(dp(10));
        item.addView(icon, iconSize);
        LinearLayout labels = column();
        labels.addView(text(title, 15, theme.text, true));
        if (detail != null) labels.addView(detail, margins(0, 2, 0));
        item.addView(labels, weighted());
        ImageView chevron = new ImageView(this);
        chevron.setImageDrawable(new RouteGlyph(RouteGlyph.CHEVRON, theme.accent, dp(16)));
        chevron.setScaleType(ImageView.ScaleType.CENTER);
        chevron.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        item.addView(chevron, new LinearLayout.LayoutParams(dp(25), dp(25)));
        item.setBackground(ripple(Color.TRANSPARENT, 12));
        item.setOnClickListener(view -> open.run());
        item.setFocusable(true);
        return item;
    }

    private String bridgeSummary() {
        Rules.BridgeSettings saved = rules.bridgeSettings();
        if (saved.mode == BridgeProfile.CUSTOM) {
            return saved.active == Rules.BACKUP_BRIDGES ? getString(R.string.my_backup_bridges) : getString(R.string.my_primary_bridges);
        }
        return getString(BridgeProfile.LABELS[saved.mode]);
    }

    private void settings(String importedBridges) {
        VeilSheet dialog = new VeilSheet(this, theme, R.string.bridges_and_method, true);
        dialog.getWindow().addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE);
        LinearLayout connection = dialog.body();
        connection.addView(text(getString(R.string.tor_connection), 14, theme.accent, true));
        RadioGroup methods = new RadioGroup(this);
        int[] buttonIds = new int[BridgeProfile.LABELS.length];
        for (int i = 0; i < buttonIds.length; i++) {
            RadioButton button = radioOption(getString(BridgeProfile.LABELS[i]), true);
            buttonIds[i] = View.generateViewId();
            button.setId(buttonIds[i]);
            RadioGroup.LayoutParams size = new RadioGroup.LayoutParams(-1, -2);
            size.bottomMargin = dp(5);
            methods.addView(button, size);
        }
        Rules.BridgeSettings savedBridges = rules.bridgeSettings();
        int[] selection = {importedBridges == null ? savedBridges.mode : BridgeProfile.CUSTOM};
        methods.check(buttonIds[selection[0]]);
        connection.addView(methods, margins(0, 8, 12));

        LinearLayout manual = column();
        manual.addView(text(getString(R.string.bridge_profile), 14, theme.accent, true));
        String[] profileNames = {getString(R.string.primary), getString(R.string.backup)};
        int[] profileSelection = {savedBridges.active};
        int[] profileIds = new int[profileNames.length];
        String[] savedLists = {savedBridges.primary, savedBridges.backup};
        String[] drafts = savedLists.clone();
        if (importedBridges != null) drafts[profileSelection[0]] = importedBridges;
        RadioGroup profiles = new RadioGroup(this);
        profiles.setOrientation(RadioGroup.HORIZONTAL);
        for (int index = 0; index < profileNames.length; index++) {
            RadioButton profile = radioOption(profileNames[index], false);
            profileIds[index] = View.generateViewId();
            profile.setId(profileIds[index]);
            RadioGroup.LayoutParams size = new RadioGroup.LayoutParams(0, -2, 1);
            if (index == 0) size.setMarginEnd(dp(7));
            profiles.addView(profile, size);
        }
        profiles.check(profileIds[profileSelection[0]]);
        manual.addView(profiles, margins(0, 8, 0));
        TextView bridgeLastSuccess = text("", 12, theme.muted, false);
        if (Traffic.privateMode) bridgeLastSuccess.setVisibility(View.GONE);
        manual.addView(bridgeLastSuccess, margins(0, 10, 15));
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
        manual.addView(text(getString(R.string.bridge_lines), 14, theme.accent, true), margins(0, 0, 5));
        manual.addView(text(getString(R.string.bridge_manual_help), 13, theme.muted, false));
        EditText bridges = input(getString(R.string.bridge_lines));
        bridges.setTypeface(Typeface.MONOSPACE);
        bridges.setTextSize(13);
        bridges.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE |
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        bridges.setMaxLines(5);
        bridges.setSaveEnabled(false);
        bridges.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        bridges.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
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
        TextView testBridges = button(getString(R.string.bridge_tests), theme.tint, theme.accent);
        buttonIcon(testBridges, RouteGlyph.PULSE, theme.accent);
        testBridges.setOnClickListener(v -> {
            try {
                bridgeChecks(BridgeProfile.custom(bridges.getText().toString()).lines);
            } catch (IllegalArgumentException e) {
                bridges.setError(UiMessages.display(this, e.getMessage()));
                bridges.requestFocus();
            }
        });
        manual.addView(testBridges, margins(0, 0, 6));
        CheckBox fallback = option(R.string.bridge_fallback);
        fallback.setChecked(importedBridges == null && savedBridges.fallback);
        TextView fallbackHint = text(getString(R.string.fallback_hint), 13, theme.muted, false);
        manual.addView(fallback, match());
        manual.addView(fallbackHint, margins(0, 0, 9));
        manual.setVisibility(selection[0] == BridgeProfile.CUSTOM ? View.VISIBLE : View.GONE);
        connection.addView(manual, match());
        LinearLayout bridgeActions = row();
        TextView getBridges = button(getString(R.string.get_bridges), theme.tint, theme.accent);
        buttonIcon(getBridges, RouteGlyph.LINK, theme.accent);
        getBridges.setOnClickListener(v -> bridgeSources());
        LinearLayout.LayoutParams getBridgesParams = weighted();
        getBridgesParams.rightMargin = dp(5);
        bridgeActions.addView(getBridges, getBridgesParams);
        TextView paste = button(getString(R.string.paste_clipboard), theme.tint, theme.accent);
        buttonIcon(paste, RouteGlyph.CLIPBOARD, theme.accent);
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
                13, theme.muted, false);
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
        dialog.addAction(R.string.cancel, false, dialog::dismiss);
        Button save = dialog.addAction(R.string.save, true, () -> {
            drafts[profileSelection[0]] = bridges.getText().toString();
            String[] lists = drafts.clone();
            for (int index = 0; index < lists.length; index++) {
                boolean required = selection[0] == BridgeProfile.CUSTOM && (index == profileSelection[0] || fallback.isChecked());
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
            if (selection[0] == BridgeProfile.CUSTOM && fallback.isChecked() && lists[0].equals(lists[1])) {
                bridges.setError(getString(R.string.duplicate_profiles));
                bridges.requestFocus();
                return;
            }
            int preferred = selection[0] == BridgeProfile.CUSTOM && fallback.isChecked()
                    ? Rules.PRIMARY_BRIDGES : profileSelection[0];
            Rules.BridgeSettings updated = new Rules.BridgeSettings(selection[0], preferred,
                    lists[Rules.PRIMARY_BRIDGES], lists[Rules.BACKUP_BRIDGES], fallback.isChecked());
            rules.setBridgeSettings(updated, rules.autoBrowser());
            if (bridgeDescription != null) bridgeDescription.setText(bridgeSummary());
            dialog.dismiss();
            boolean changed = updated.mode != savedBridges.mode || updated.mode == BridgeProfile.CUSTOM &&
                    (updated.active != savedBridges.active || updated.fallback != savedBridges.fallback
                            || (updated.fallback && !updated.backup.equals(savedBridges.backup))
                            || !updated.activeBridges().equals(savedBridges.activeBridges()));
            if (changed && Traffic.running) {
                if (Traffic.canReconnect) startService(new Intent(this, RouteVpn.class).setAction(RouteVpn.RECONNECT));
                else toast(getString(R.string.restart_to_apply));
            }
        });
        buttonIcon(save, RouteGlyph.CHECK, theme.onPrimary);
        dialog.show();
    }

    private String bridgeHistory(String line) {
        if (Traffic.privateMode) return "";
        long time = BridgeCheck.last(this, line);
        return time == 0 ? getString(R.string.no_bridge_success)
                : getString(R.string.last_connection, DateUtils.formatDateTime(this, time,
                        DateUtils.FORMAT_SHOW_DATE | DateUtils.FORMAT_SHOW_TIME));
    }

    private void bridgeChecks(List<String> lines) {
        VeilSheet sheet = protectedSheet(R.string.bridge_tests);
        LinearLayout content = sheet.body();
        content.addView(text(getString(R.string.bridge_test_hint), 14, theme.muted, false), margins(0, 0, 12));
        List<TextView> states = new ArrayList<>();
        List<TextView> dates = new ArrayList<>();
        List<View> controls = new ArrayList<>();
        BridgeCheck check = new BridgeCheck(this);
        sheet.addAction(R.string.close, false, sheet::dismiss);
        Button all = sheet.addAction(R.string.bridge_test_all, true, null);
        controls.add(all);
        Consumer<Integer> run = only -> {
            controls.forEach(button -> button.setEnabled(false));
            check.start(lines, only, (index, message) -> {
                TextView state = states.get(index);
                state.setVisibility(View.VISIBLE);
                state.setText(message);
                state.setTextColor(message == R.string.bridge_ok ? theme.accent : theme.text);
                if (message == R.string.bridge_ok) dates.get(index).setText(bridgeHistory(lines.get(index)));
            }, () -> controls.forEach(button -> button.setEnabled(true)));
        };
        all.setOnClickListener(v -> run.accept(-1));
        for (int i = 0; i < lines.size(); i++) {
            int index = i;
            String line = lines.get(i);
            String type = line.startsWith("obfs4 ") ? "obfs4" : line.startsWith("webtunnel ") ? "WebTunnel"
                    : line.startsWith("snowflake ") ? "Snowflake" : "Tor";
            LinearLayout card = panel();
            card.setPadding(dp(12), dp(8), dp(10), dp(10));
            LinearLayout row = row();
            String title = getString(R.string.bridge_number, i + 1, type);
            row.addView(text(title, 15, theme.text, true), weighted());
            TextView test = button(getString(R.string.bridge_test_one), theme.tint, theme.accent);
            test.setContentDescription(getString(R.string.bridge_test_one) + " · " + title);
            test.setOnClickListener(v -> run.accept(index));
            controls.add(test);
            row.addView(test);
            card.addView(row, match());
            TextView state = text("", 14, theme.accent, true);
            state.setVisibility(View.GONE);
            state.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
            TextView history = text(bridgeHistory(line), 12, theme.muted, false);
            states.add(state);
            dates.add(history);
            card.addView(state, match());
            if (!Traffic.privateMode) card.addView(history, margins(0, 2, 0));
            content.addView(card, margins(0, 0, 7));
        }
        sheet.setOnDismissListener(d -> check.cancel());
        sheet.show();
    }

    private RadioButton radioOption(String label, boolean indicatorAtEnd) {
        RadioButton button = new RadioButton(this);
        button.setText(label);
        button.setTextColor(theme.text);
        button.setTextSize(14);
        button.setMinHeight(dp(46));
        button.setGravity(Gravity.CENTER_VERTICAL);
        button.setPaddingRelative(dp(12), dp(6), dp(12), dp(6));
        button.setCompoundDrawablePadding(dp(8));
        button.setBackgroundTintList(null);
        button.setButtonDrawable(null);
        StateListDrawable indicator = new StateListDrawable();
        int[] selected = {android.R.attr.state_checked};
        indicator.addState(selected, new RouteGlyph(RouteGlyph.RADIO_ON, theme.accent, dp(21)));
        indicator.addState(new int[0], new RouteGlyph(RouteGlyph.RADIO, theme.muted, dp(21)));
        indicator.setBounds(0, 0, dp(21), dp(21));
        button.setCompoundDrawablesRelative(indicatorAtEnd ? null : indicator, null,
                indicatorAtEnd ? indicator : null, null);
        StateListDrawable background = new StateListDrawable();
        background.addState(selected, borderedRipple(theme.tint, 11));
        background.addState(new int[0], borderedRipple(theme.card, 11));
        button.setBackground(background);
        return button;
    }

    private void buttonIcon(TextView button, int icon, int color) {
        button.setCompoundDrawablesRelative(new RouteGlyph(icon, color, dp(16)), null, null, null);
        button.setCompoundDrawablePadding(dp(5));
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

    private void widgetPreview() {
        VeilSheet sheet = new VeilSheet(this, theme, R.string.widget_title, true);
        View preview = VeilWidget.views(this, false).apply(this, sheet.body());
        sheet.body().addView(preview, new LinearLayout.LayoutParams(-1, dp(82)));
        android.appwidget.AppWidgetManager manager = getSystemService(android.appwidget.AppWidgetManager.class);
        boolean pin = manager != null && manager.isRequestPinAppWidgetSupported();
        sheet.body().addView(text(getString(R.string.widget_hint), 14, theme.text, false), margins(0, 16, 4));
        sheet.body().addView(text(getString(R.string.widget_manual), 13, theme.muted, false), margins(0, 5, 4));
        sheet.addAction(R.string.close, false, sheet::dismiss);
        if (pin) sheet.addAction(R.string.add, true, () -> {
            try {
                if (manager.requestPinAppWidget(VeilWidget.component(this), null, null)) {
                    sheet.dismiss();
                    return;
                }
            } catch (IllegalStateException | SecurityException ignored) {}
            toast(getString(R.string.widget_manual));
        });
        sheet.show();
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
        TextView view = text(label, 14, theme.muted, false);
        view.setPadding(dp(14), dp(13), dp(14), dp(13));
        view.setBackground(surface(theme.card, 14));
        return view;
    }

    private String modeName(int mode, boolean browser) {
        if (mode == Rules.ALL) return getString(R.string.veil_all_tcp);
        if (mode == Rules.DOMAINS) return getString(browser ? R.string.normal_with_site_rules : R.string.by_site);
        return getString(R.string.normal_connection);
    }

    private LinearLayout panel() {
        LinearLayout panel = column();
        panel.setBackground(surface(theme.card, 18));
        panel.setPadding(dp(14), dp(12), dp(14), dp(12));
        return panel;
    }

    private View divider() {
        View view = new View(this);
        view.setBackgroundColor(theme.border);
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
        if (bold) text.setTypeface(Typeface.create(Typeface.DEFAULT, 700, false));
        return text;
    }

    private TextView chip(String value, int fill, int color) {
        TextView chip = text(value, 12, color, true);
        chip.setPadding(dp(10), dp(7), dp(10), dp(7));
        chip.setBackground(shape(fill, 22));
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
        edit.setHorizontalScrollBarEnabled(false);
        edit.setTextSize(15);
        edit.setTextColor(theme.text);
        edit.setHintTextColor(theme.muted);
        edit.setHint(hint);
        edit.setPadding(dp(12), dp(9), dp(12), dp(9));
        edit.setBackground(surface(theme.input, 13));
        return edit;
    }

    private GradientDrawable shape(int color, int radius) {
        return theme.shape(this, color, radius);
    }

    private GradientDrawable surface(int color, int radius) {
        return theme.surface(this, color, radius);
    }

    private RippleDrawable ripple(int color, int radius) {
        return theme.ripple(this, color, radius);
    }

    private Drawable outline(int radius) {
        return surface(Color.TRANSPARENT, radius);
    }

    private Drawable borderedRipple(int color, int radius) {
        return new RippleDrawable(ColorStateList.valueOf(theme.light ? 0x236537A7 : 0x2CE1C4FC),
                surface(color, radius), shape(Color.WHITE, radius));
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
