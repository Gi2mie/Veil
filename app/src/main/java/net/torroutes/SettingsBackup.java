package net.torroutes;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

final class SettingsBackup {
    private static final int FULL = 1;
    private static final int RULES_ONLY = 2;
    static final int MAX_BYTES = 512 * 1024;

    final Map<String, Integer> apps;
    final Set<String> sites;
    final Set<String> directSites;
    final Rules.BridgeSettings bridges;
    final boolean autoBrowser;
    final Rules.ExitCountries exitCountries;

    SettingsBackup(Map<String, Integer> apps, Set<String> sites, Rules.BridgeSettings bridges,
                   boolean autoBrowser, Rules.ExitCountries exitCountries) {
        this(apps, sites, bridges, autoBrowser, exitCountries, Collections.emptySet());
    }

    SettingsBackup(Map<String, Integer> apps, Set<String> sites, Rules.BridgeSettings bridges,
                   boolean autoBrowser, Rules.ExitCountries exitCountries, Set<String> directSites) {
        this.directSites = Collections.unmodifiableSet(new TreeSet<>(directSites));
        this.apps = Collections.unmodifiableMap(new LinkedHashMap<>(apps));
        this.sites = Collections.unmodifiableSet(new TreeSet<>(sites));
        this.bridges = bridges;
        this.autoBrowser = autoBrowser;
        this.exitCountries = exitCountries;
    }

    byte[] encode(boolean includeBridges) throws JSONException {
        JSONObject data = new JSONObject();
        data.put("format", includeBridges ? FULL : RULES_ONLY);
        data.put("apps", new JSONObject(apps));
        data.put("sites", new JSONArray(sites));
        data.put("directSites", new JSONArray(directSites));
        if (includeBridges) {
            if (bridges == null) throw new JSONException("No connection settings");
            data.put("method", bridges.mode);
            data.put("bridges", bridges.activeBridges());
            data.put("bridgeProfiles", new JSONObject().put("active", bridges.active)
                    .put("primary", bridges.primary).put("backup", bridges.backup));
            data.put("autoBrowser", autoBrowser);
        }
        data.put("appExitCountries", new JSONObject(exitCountries.apps));
        data.put("siteExitCountries", new JSONObject(exitCountries.sites));
        byte[] encoded = (data.toString(2) + "\n").getBytes(StandardCharsets.UTF_8);
        if (encoded.length > MAX_BYTES) throw new JSONException("Файл настроек слишком большой");
        return encoded;
    }

    static byte[] readFile(InputStream input) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        for (int count; (count = input.read(buffer)) != -1;) {
            if (bytes.size() + count > MAX_BYTES + BackupFile.OVERHEAD) throw new IOException("Файл настроек слишком большой");
            bytes.write(buffer, 0, count);
        }
        return bytes.toByteArray();
    }

    static SettingsBackup parse(byte[] bytes) throws IOException, JSONException {
        if (bytes.length > MAX_BYTES) throw new IOException("Файл настроек слишком большой");
        String text = StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString();
        return decode(text);
    }

    static SettingsBackup decode(String text) throws JSONException {
        JSONObject data = new JSONObject(text);
        int format = readInteger(data, "format");
        if (format != FULL && format != RULES_ONLY) throw new JSONException("Формат настроек не поддерживается");

        JSONObject appRules = data.getJSONObject("apps");
        Map<String, Integer> apps = new LinkedHashMap<>();
        Iterator<String> packages = appRules.keys();
        while (packages.hasNext()) {
            String name = packages.next();
            if (!Rules.validPackageName(name)) {
                throw new JSONException("В файле есть некорректное имя приложения");
            }
            int mode = readInteger(appRules, name);
            if (mode != Rules.ALL && mode != Rules.DOMAINS) {
                throw new JSONException("В файле есть неизвестный режим приложения");
            }
            if (!Rules.isExcluded(name)) apps.put(name, mode);
        }

        JSONArray siteRules = data.getJSONArray("sites");
        Set<String> sites = new TreeSet<>();
        for (int i = 0; i < siteRules.length(); i++) {
            Object value = siteRules.get(i);
            String domain = value instanceof String ? Rules.parseDomain((String) value) : null;
            if (domain == null) throw new JSONException("В файле есть некорректный домен");
            sites.add(domain);
        }

        Set<String> directSites = new TreeSet<>();
        if (data.has("directSites")) {
            JSONArray exceptions = data.getJSONArray("directSites");
            for (int i = 0; i < exceptions.length(); i++) {
                Object item = exceptions.get(i);
                String host = item instanceof String ? Rules.parseDomain((String) item) : null;
                if (host == null || !host.equals(item) || host.endsWith(".onion") || sites.contains(host))
                    throw new JSONException("Invalid direct site");
                directSites.add(host);
            }
        }
        Rules.ExitCountries countries = new Rules.ExitCountries(
                readCountries(data, "appExitCountries", sites, true),
                readCountries(data, "siteExitCountries", sites, false));
        if (format == RULES_ONLY) return new SettingsBackup(apps, sites, null, false, countries, directSites);

        int method = readInteger(data, "method");
        if (method < BridgeProfile.AUTO || method > BridgeProfile.ORBOT) {
            throw new JSONException("В файле есть неизвестный способ подключения");
        }
        int active = Rules.PRIMARY_BRIDGES;
        String primary = readBridgeText(data, "bridges");
        String backup = "";
        if (data.has("bridgeProfiles")) {
            JSONObject profiles = data.getJSONObject("bridgeProfiles");
            active = readInteger(profiles, "active");
            if (active != Rules.PRIMARY_BRIDGES && active != Rules.BACKUP_BRIDGES) {
                throw new JSONException("В файле есть неизвестный профиль мостов");
            }
            primary = readBridgeText(profiles, "primary");
            backup = readBridgeText(profiles, "backup");
        }
        if (method == BridgeProfile.CUSTOM) {
            try {
                if (active == Rules.PRIMARY_BRIDGES) primary = normalizeActiveBridges(primary);
                else backup = normalizeActiveBridges(backup);
            } catch (IllegalArgumentException e) {
                throw new JSONException(e.getMessage());
            }
        }
        Object auto = data.get("autoBrowser");
        if (!(auto instanceof Boolean)) throw new JSONException("Проверь параметр запуска Tor Browser");

        // Consent to switching profiles is local to this device and is never imported.
        return new SettingsBackup(apps, sites, new Rules.BridgeSettings(method, active, primary, backup), (Boolean) auto, countries, directSites);
    }

    private static Map<String, String> readCountries(JSONObject data, String key, Set<String> sites,
                                                      boolean app) throws JSONException {
        Map<String, String> countries = new LinkedHashMap<>();
        if (!data.has(key)) return countries;
        JSONObject rules = data.getJSONObject(key);
        Iterator<String> keys = rules.keys();
        while (keys.hasNext()) {
            String name = keys.next();
            String normalized = app ? name : Rules.parseDomain(name);
            boolean valid = app ? Rules.validPackageName(name) : normalized != null
                    && sites.contains(normalized) && !normalized.endsWith(".onion");
            if (!valid) throw new JSONException("Некорректное правило страны выхода");
            Object value = rules.get(name);
            String code = value instanceof String ? Rules.countryCode((String) value) : null;
            if (code == null) throw new JSONException("Неизвестная страна выхода в файле настроек");
            if (!app || !Rules.isExcluded(name)) countries.put(normalized, code);
        }
        return countries;
    }

    private static String readBridgeText(JSONObject data, String key) throws JSONException {
        Object value = data.get(key);
        if (!(value instanceof String) || ((String) value).length() > 20_000) {
            throw new JSONException("Проверь список мостов в файле");
        }
        return (String) value;
    }

    private static String normalizeActiveBridges(String input) {
        return String.join("\n", BridgeProfile.custom(input).lines);
    }

    private static int readInteger(JSONObject object, String key) throws JSONException {
        Object value = object.get(key);
        if (!(value instanceof Number)) throw new JSONException("В файле настроек ожидалось целое число");
        Number number = (Number) value;
        int integer = number.intValue();
        if (number.doubleValue() != integer) throw new JSONException("В файле настроек ожидалось целое число");
        return integer;
    }
}
