package net.torroutes;

import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.content.SharedPreferences;

import java.net.IDN;
import java.net.URI;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Pattern;

import org.json.JSONException;
import org.json.JSONObject;

final class Rules {
    static final int ALL = 1;
    static final int DOMAINS = 2;
    static final String TOR_BROWSER = "org.torproject.torbrowser";
    static final int PRIMARY_BRIDGES = 0;
    static final int BACKUP_BRIDGES = 1;
    private static final Object SETTINGS_LOCK = new Object();
    private static final String APP_COUNTRIES = "app_exit_countries";
    private static final String SITE_COUNTRIES = "site_exit_countries";
    private static final Set<String> COUNTRY_CODES = new HashSet<>(Arrays.asList(Locale.getISOCountries()));
    private static final Pattern PACKAGE = Pattern.compile("[A-Za-z][A-Za-z0-9_]*(?:\\.[A-Za-z][A-Za-z0-9_]*)+");
    private static final String[] BRIDGE_TEXT_KEYS = {"custom_bridges", "backup_bridges"};
    private static final String[] BRIDGE_SUCCESS_KEYS = {"primary_bridge_success", "backup_bridge_success"};

    static final class BridgeSettings {
        final int mode;
        final int active;
        final String primary;
        final String backup;
        final boolean fallback;

        BridgeSettings(int mode, int active, String primary, String backup) {
            this(mode, active, primary, backup, false);
        }

        BridgeSettings(int mode, int active, String primary, String backup, boolean fallback) {
            this.mode = mode;
            this.active = active;
            this.primary = primary;
            this.backup = backup;
            this.fallback = fallback && mode == BridgeProfile.CUSTOM && active == PRIMARY_BRIDGES
                    && !primary.isEmpty() && !backup.isEmpty() && !primary.equals(backup);
        }

        String activeBridges() {
            return active == BACKUP_BRIDGES ? backup : primary;
        }
    }

    static final class ExitCountries {
        final Map<String, String> apps;
        final Map<String, String> sites;

        ExitCountries(Map<String, String> apps, Map<String, String> sites) {
            this.apps = Collections.unmodifiableMap(new LinkedHashMap<>(apps));
            this.sites = Collections.unmodifiableMap(new LinkedHashMap<>(sites));
        }

        String forApp(String packageName) { return apps.get(packageName); }

        String forSite(String matchedDomain) { return sites.get(matchedDomain); }

        String resolve(String matchedDomain, String packageName) {
            return resolveForScope(matchedDomain, forApp(packageName));
        }

        String resolveForScope(String matchedDomain, String appCountry) {
            // A matched rule with no country explicitly selects Auto.
            return matchedDomain == null ? appCountry : forSite(matchedDomain);
        }
    }

    static final class Route {
        final String site;
        final boolean tor;
        final String country;

        Route(String site, boolean tor, String country) {
            this.site = site;
            this.tor = tor;
            this.country = country;
        }
    }

    static final class RoutingState {
        final Map<String, Integer> apps;
        final Set<String> domains;
        final Set<String> directSites;
        final Set<String> allSites;
        final ExitCountries countries;

        RoutingState(Map<String, Integer> apps, Set<String> domains, ExitCountries countries) {
            this(apps, domains, countries, Collections.emptySet());
        }

        RoutingState(Map<String, Integer> apps, Set<String> domains, ExitCountries countries, Set<String> directSites) {
            this.directSites = Collections.unmodifiableSet(new HashSet<>(directSites));
            this.apps = Collections.unmodifiableMap(new LinkedHashMap<>(apps));
            this.domains = Collections.unmodifiableSet(new HashSet<>(domains));
            Set<String> combined = new HashSet<>(domains);
            combined.addAll(directSites);
            this.allSites = Collections.unmodifiableSet(combined);
            this.countries = countries;
        }

        String matchSite(String host, boolean unknown) {
            // Compare both kinds of rules in a single, most-specific-first search.
            // Never allow a direct exception for an unidentifiable app or onion service.
            return matchingDomain(unknown || host.endsWith(".onion") ? domains : allSites, host);
        }

        Route route(int mode, String host, boolean unknown, String appCountry) {
            String site = matchSite(host, unknown);
            boolean onion = host.endsWith(".onion");
            boolean tor = unknown || host.isEmpty() || onion
                    || (site == null ? mode == ALL : domains.contains(site));
            String country = tor && !onion ? countries.resolveForScope(site, appCountry) : null;
            return new Route(site, tor, country);
        }

        Map<String, Integer> appModes(Set<String> browsers) {
            Map<String, Integer> modes = new LinkedHashMap<>(apps);
            if (!domains.isEmpty()) {
                for (String browser : browsers) modes.putIfAbsent(browser, DOMAINS);
            }
            return modes;
        }

        @Override public boolean equals(Object other) {
            if (!(other instanceof RoutingState)) return false;
            RoutingState state = (RoutingState) other;
            return apps.equals(state.apps) && domains.equals(state.domains)
                    && directSites.equals(state.directSites) && countries.apps.equals(state.countries.apps) && countries.sites.equals(state.countries.sites);
        }

        @Override public int hashCode() {
            return Objects.hash(apps, domains, directSites, countries.apps, countries.sites);
        }
    }

    private final Context context;
    private final SharedPreferences preferences;

    Rules(Context context) {
        this.context = context;
        preferences = context.getSharedPreferences("rules", Context.MODE_PRIVATE);
    }

    void loadModes() {
        Traffic.setPrivate(preferences.getBoolean("private_mode", false));
        Traffic.powerSaving = preferences.getBoolean("power_saving", false);
    }

    void setPrivate(boolean value) {
        Traffic.setPrivate(value);
        preferences.edit().putBoolean("private_mode", value).apply();
    }

    void setPowerSaving(boolean value) {
        Traffic.powerSaving = value;
        preferences.edit().putBoolean("power_saving", value).apply();
    }

    Set<String> favorites() {
        return new HashSet<>(preferences.getStringSet("favorite_exits", Collections.emptySet()));
    }

    void toggleFavorite(String code) {
        String country = countryCode(code);
        if (country == null) return;
        Set<String> next = favorites();
        if (!next.remove(country)) next.add(country);
        preferences.edit().putStringSet("favorite_exits", next).apply();
    }

    private JSONObject apps() {
        try {
            return new JSONObject(preferences.getString("apps", "{}"));
        } catch (Exception e) {
            return new JSONObject();
        }
    }

    void setAppMode(String name, int mode) {
        synchronized (SETTINGS_LOCK) {
            JSONObject data = apps();
            SharedPreferences.Editor edit = preferences.edit();
            if (mode == 0) {
                data.remove(name);
                Map<String, String> countries = countryMap(true);
                if (countries.remove(name) != null) edit.putString(APP_COUNTRIES, new JSONObject(countries).toString());
            } else {
                try {
                    data.put(name, mode);
                } catch (JSONException e) {
                    throw new IllegalArgumentException(e);
                }
            }
            edit.putString("apps", data.toString()).apply();
        }
    }

    Map<String, Integer> appModes(Set<String> installedBrowsers) {
        Map<String, Integer> modes = explicitAppModes();
        if (!domains().isEmpty()) {
            for (String browser : installedBrowsers) modes.putIfAbsent(browser, DOMAINS);
        }
        return modes;
    }

    RoutingState routingState() {
        synchronized (SETTINGS_LOCK) {
            return new RoutingState(explicitAppModes(), domains(), exitCountries(), directSites());
        }
    }

    boolean hasRouteSettings() {
        return !domains().isEmpty() || appModes(Collections.emptySet()).containsValue(ALL);
    }

    boolean applyBatch(RuleBatch action, Set<String> keys, boolean apps, String country) {
        synchronized (SETTINGS_LOCK) {
            RoutingState next = action.edit(routingState(), keys, apps, country);
            if (Traffic.running && next.domains.isEmpty() && !next.apps.containsValue(ALL)) return false;
            preferences.edit().putString("apps", new JSONObject(next.apps).toString())
                    .putStringSet("domains", new TreeSet<>(next.domains))
                    .putStringSet("direct_sites", new TreeSet<>(next.directSites))
                    .putString(APP_COUNTRIES, new JSONObject(next.countries.apps).toString())
                    .putString(SITE_COUNTRIES, new JSONObject(next.countries.sites).toString()).apply();
            return true;
        }
    }

    Set<String> browsers() {
        PackageManager manager = context.getPackageManager();
        Set<String> browsers = new LinkedHashSet<>();
        for (String scheme : new String[]{"https", "http"}) {
            Intent web = new Intent(Intent.ACTION_VIEW, Uri.parse(scheme + "://torroutes.invalid"))
                    .addCategory(Intent.CATEGORY_BROWSABLE);
            int flags = PackageManager.MATCH_DEFAULT_ONLY | PackageManager.GET_RESOLVED_FILTER
                    | PackageManager.MATCH_ALL;
            for (ResolveInfo activity : manager.queryIntentActivities(web, flags)) {
                if (activity.filter == null || activity.filter.countDataAuthorities() == 0) {
                    addBrowser(browsers, activity.activityInfo.packageName);
                }
            }
        }
        Intent browser = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_APP_BROWSER);
        for (ResolveInfo activity : manager.queryIntentActivities(browser, 0)) {
            addBrowser(browsers, activity.activityInfo.packageName);
        }
        Intent customTabs = new Intent("android.support.customtabs.action.CustomTabsService");
        for (ResolveInfo service : manager.queryIntentServices(customTabs, 0)) {
            addBrowser(browsers, service.serviceInfo.packageName);
        }
        return browsers;
    }

    private void addBrowser(Set<String> browsers, String name) {
        if (!isExcluded(name) && !name.equals("android") && !name.equals("com.android.intentresolver")) {
            browsers.add(name);
        }
    }

    static boolean isExcluded(String name) {
        return name.equals("net.torroutes") || name.equals("net.torroutes.app") || name.equals("net.torroutes.app.test") ||
                name.equals(TOR_BROWSER) || name.startsWith(TOR_BROWSER + "_") ||
                name.equals(ExternalTor.ORBOT_PACKAGE);
    }

    SettingsBackup snapshot() {
        synchronized (SETTINGS_LOCK) {
            return new SettingsBackup(explicitAppModes(), domains(), bridgeSettings(), autoBrowser(), exitCountries(), directSites());
        }
    }

    private Map<String, Integer> explicitAppModes() {
        Map<String, Integer> modes = new LinkedHashMap<>();
        JSONObject data = apps();
        data.keys().forEachRemaining(name -> {
            int mode = data.optInt(name);
            if ((mode == ALL || mode == DOMAINS) && !isExcluded(name)) modes.put(name, mode);
        });
        return modes;
    }

    void restore(SettingsBackup backup) throws JSONException {
        restore(backup, true);
    }

    void applyLocalProfile(SettingsBackup backup) throws JSONException {
        restore(backup, false);
    }

    private void restore(SettingsBackup backup, boolean waitForDisk) throws JSONException {
        JSONObject appData = new JSONObject();
        for (Map.Entry<String, Integer> rule : backup.apps.entrySet()) appData.put(rule.getKey(), rule.getValue());
        synchronized (SETTINGS_LOCK) {
            SharedPreferences.Editor edit = preferences.edit().putString("apps", appData.toString())
                    .putStringSet("domains", new TreeSet<>(backup.sites))
                    .putStringSet("direct_sites", new TreeSet<>(backup.directSites))
                    .putString(APP_COUNTRIES, new JSONObject(backup.exitCountries.apps).toString())
                    .putString(SITE_COUNTRIES, new JSONObject(backup.exitCountries.sites).toString());
            // A rules-only file must not change the connection method or either private profile.
            if (backup.bridges != null) {
                writeBridges(edit.putBoolean("auto_browser", backup.autoBrowser), backup.bridges);
            }
            if (!waitForDisk) edit.apply();
            else if (!edit.commit()) {
                throw new JSONException("Android не сохранил настройки");
            }
        }
    }

    static boolean ownsApp(String scope, String packageName) {
        return scope.equals(packageName) || ("+" + scope + "+").contains("+" + packageName + "+");
    }

    static boolean matchesDomain(String domain, String host) {
        return host.equals(domain) || host.endsWith("." + domain);
    }

    static boolean validPackageName(String name) {
        return name != null && name.length() <= 255 && PACKAGE.matcher(name).matches();
    }

    static String countryCode(String value) {
        if (value == null) return null;
        String code = value.trim().toUpperCase(Locale.ROOT);
        return COUNTRY_CODES.contains(code) ? code : null;
    }

    private Map<String, String> countryMap(boolean app) {
        Map<String, String> values = new LinkedHashMap<>();
        try {
            JSONObject json = new JSONObject(preferences.getString(app ? APP_COUNTRIES : SITE_COUNTRIES, "{}"));
            json.keys().forEachRemaining(key -> {
                String code = countryCode(json.optString(key, null));
                if (code != null) values.put(key, code);
            });
        } catch (JSONException | ClassCastException ignored) {
            return values;
        }
        return values;
    }

    ExitCountries exitCountries() {
        synchronized (SETTINGS_LOCK) {
            return new ExitCountries(countryMap(true), countryMap(false));
        }
    }

    String exitCountry(String key, boolean app) {
        return key == null ? null : countryMap(app).get(key);
    }

    String resolveExitCountry(String matchedSite, String packageName) {
        return exitCountries().resolve(matchedSite, packageName);
    }

    void setExitCountry(String key, boolean app, String value) {
        String code = countryCode(value);
        if (value != null && code == null) throw new IllegalArgumentException("Неизвестная страна выхода");
        synchronized (SETTINGS_LOCK) {
            Map<String, String> countries = countryMap(app);
            if (code == null) {
                countries.remove(key);
            } else {
                boolean eligible = app ? validPackageName(key) && !isExcluded(key)
                        : key != null && domains().contains(key) && !key.endsWith(".onion");
                if (!eligible) throw new IllegalArgumentException("Сначала добавь правило для Tor");
                countries.put(key, code);
            }
            preferences.edit().putString(app ? APP_COUNTRIES : SITE_COUNTRIES, new JSONObject(countries).toString()).apply();
        }
    }

    int bridgeMode() {
        int mode = preferences.getInt("bridge_mode", BridgeProfile.AUTO);
        return mode >= BridgeProfile.AUTO && mode <= BridgeProfile.ORBOT ? mode : BridgeProfile.AUTO;
    }

    BridgeSettings bridgeSettings() {
        synchronized (SETTINGS_LOCK) {
            int active = preferences.getInt("active_bridge_profile", PRIMARY_BRIDGES);
            return new BridgeSettings(bridgeMode(), active == BACKUP_BRIDGES ? BACKUP_BRIDGES : PRIMARY_BRIDGES,
                    bridgeText(PRIMARY_BRIDGES), bridgeText(BACKUP_BRIDGES),
                    preferences.getBoolean("allow_backup_bridges", false));
        }
    }

    void setBridgeSettings(BridgeSettings bridges, boolean autoBrowser) {
        synchronized (SETTINGS_LOCK) {
            writeBridges(preferences.edit().putBoolean("auto_browser", autoBrowser), bridges).apply();
        }
    }

    private SharedPreferences.Editor writeBridges(SharedPreferences.Editor edit, BridgeSettings bridges) {
        edit.putInt("bridge_mode", bridges.mode).putInt("active_bridge_profile", bridges.active)
                .putBoolean("allow_backup_bridges", bridges.fallback)
                .putString(BRIDGE_TEXT_KEYS[PRIMARY_BRIDGES], bridges.primary)
                .putString(BRIDGE_TEXT_KEYS[BACKUP_BRIDGES], bridges.backup);
        if (!bridgeText(PRIMARY_BRIDGES).equals(bridges.primary)) edit.remove(BRIDGE_SUCCESS_KEYS[PRIMARY_BRIDGES]);
        if (!bridgeText(BACKUP_BRIDGES).equals(bridges.backup)) edit.remove(BRIDGE_SUCCESS_KEYS[BACKUP_BRIDGES]);
        return edit;
    }

    private String bridgeText(int profile) {
        return preferences.getString(BRIDGE_TEXT_KEYS[profile], "");
    }

    long lastBridgeSuccess(int profile) {
        return preferences.getLong(BRIDGE_SUCCESS_KEYS[profile], 0);
    }

    void recordBridgeSuccess(BridgeSettings attempted) {
        if (Traffic.privateMode) return;
        synchronized (SETTINGS_LOCK) {
            if (bridgeText(attempted.active).equals(attempted.activeBridges())) {
                preferences.edit().putLong(BRIDGE_SUCCESS_KEYS[attempted.active], System.currentTimeMillis()).apply();
                java.util.List<String> lines = BridgeProfile.parse(attempted.activeBridges());
                if (lines.size() == 1) BridgeCheck.remember(context, lines.get(0));
            }
        }
    }

    TreeSet<String> domains() {
        return new TreeSet<>(preferences.getStringSet("domains", new TreeSet<>()));
    }

    TreeSet<String> directSites() {
        return new TreeSet<>(preferences.getStringSet("direct_sites", Collections.emptySet()));
    }

    boolean addDomain(String domain) {
        return addDomains(Collections.singleton(domain), false) > 0;
    }

    int addDomains(Set<String> additions, boolean direct) {
        synchronized (SETTINGS_LOCK) {
            TreeSet<String> sites = domains(), exceptions = directSites();
            Set<String> target = direct ? exceptions : sites;
            int before = target.size();
            for (String domain : additions) {
                if (direct && domain.endsWith(".onion")) throw new IllegalArgumentException();
                if (!sites.contains(domain) && !exceptions.contains(domain)) target.add(domain);
            }
            int added = target.size() - before;
            if (added > 0) preferences.edit().putStringSet(direct ? "direct_sites" : "domains", target).apply();
            return added;
        }
    }

    boolean removeDomain(String domain) {
        return editDomain(domain, null, false);
    }

    boolean editDomain(String domain, String replacement, boolean direct) {
        synchronized (SETTINGS_LOCK) {
            TreeSet<String> sites = domains(), exceptions = directSites();
            if (!sites.remove(domain) && !exceptions.remove(domain)) return false;
            Map<String, String> countries = countryMap(false);
            String country = countries.remove(domain);
            if (replacement != null) {
                if (sites.contains(replacement) || exceptions.contains(replacement)) return false;
                if (direct && replacement.endsWith(".onion")) throw new IllegalArgumentException();
                (direct ? exceptions : sites).add(replacement);
                if (!direct && country != null && !replacement.endsWith(".onion")) countries.put(replacement, country);
            }
            preferences.edit().putStringSet("domains", sites).putStringSet("direct_sites", exceptions)
                    .putString(SITE_COUNTRIES, new JSONObject(countries).toString()).apply();
            return true;
        }
    }

    boolean autoBrowser() {
        return preferences.getBoolean("auto_browser", false);
    }

    static String matchingDomain(Set<String> domains, String host) {
        String suffix = host;
        while (!suffix.isEmpty()) {
            if (domains.contains(suffix)) return suffix;
            int firstDot = suffix.indexOf('.');
            if (firstDot == -1) break;
            suffix = suffix.substring(firstDot + 1);
        }
        return null;
    }

    static String parseDomain(String input) {
        if (input == null) return null;
        try {
            String text = input.trim();
            URI uri = URI.create(text.matches("^[a-zA-Z][a-zA-Z0-9+.-]*://.*") ? text : "https://" + text);
            if (!"https".equalsIgnoreCase(uri.getScheme()) && !"http".equalsIgnoreCase(uri.getScheme())) return null;
            String host = uri.getRawAuthority();
            if (host == null || host.contains("@") || host.contains("[") || host.contains("%")) return null;
            int portSeparator = host.indexOf(':');
            if (portSeparator >= 0) {
                String port = host.substring(portSeparator + 1);
                if (!port.matches("[0-9]{1,5}")) return null;
                int number = Integer.parseInt(port);
                if (number < 1 || number > 65535) return null;
                host = host.substring(0, portSeparator);
            }
            host = host.replaceFirst("\\.$", "");
            host = IDN.toASCII(host, IDN.USE_STD3_ASCII_RULES).toLowerCase(java.util.Locale.ROOT);
            if (host.length() > 253 || host.indexOf('.') < 1 ||
                    !host.matches("[a-z0-9-]+(?:\\.[a-z0-9-]+)+") ||
                    host.matches("[0-9.]+")) return null;
            return host;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    static final class SiteBatch {
        final Set<String> domains = new TreeSet<>();
        int errorLine;

        SiteBatch(String input) {
            String[] lines = input.split("\\r\\n|[\\r\\n]");
            for (int i = 0; i < lines.length; i++) {
                if (lines[i].trim().isEmpty()) continue;
                String parsed = parseDomain(lines[i]);
                if (parsed == null) {
                    errorLine = i + 1;
                    domains.clear();
                    break;
                }
                domains.add(parsed);
            }
        }
    }
}
