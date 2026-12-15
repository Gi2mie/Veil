package net.torroutes;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class BridgeProfile {
    static final int AUTO = 0;
    static final int SNOWFLAKE = 1;
    static final int CUSTOM = 2;
    static final int DIRECT = 3;

    static final int ORBOT = 4;
    static final int[] LABELS = {R.string.bridge_auto, R.string.bridge_snowflake, R.string.bridge_custom,
            R.string.direct, R.string.bridge_orbot};

    // Public Snowflake bridge published in Tor Project's little-t-tor bridge guide.
    private static final String SNOWFLAKE_LINE =
            "snowflake 192.0.2.3:80 2B280B23E1107BB62ABFC40DDCC8824814F80A72 " +
            "fingerprint=2B280B23E1107BB62ABFC40DDCC8824814F80A72 " +
            "url=https://1098762253.rsc.cdn77.org front=www.phpmyadmin.net,cdn.zk.mk " +
            "ice=stun:stun.antisip.com:3478,stun:stun.epygi.com:3478,stun:stun.uls.co.za:3478," +
            "stun:stun.voipgate.com:3478,stun:stun.mixvoip.com:3478,stun:stun.nextcloud.com:3478," +
            "stun:stun.bethesda.net:3478,stun:stun.nextcloud.com:443 utls-imitate=hellorandomizedalpn";

    private static final Pattern ENDPOINT = Pattern.compile(
            "(?:[A-Za-z0-9][A-Za-z0-9.-]{0,252}|\\[[A-Fa-f0-9:.]+\\]):([0-9]{1,5})");
    private static final Pattern FINGERPRINT = Pattern.compile("[0-9A-Fa-f]{40}");
    private static final Pattern ARGUMENT = Pattern.compile("[A-Za-z0-9_-]+=[!-~]+");
    private static final Pattern IMPORT_LINE =
            Pattern.compile("(?i)^(?:bridge|obfs4|webtunnel|snowflake)[ \t]+.*");
    private static final Pattern IMPORT_CONTINUATION =
            Pattern.compile("[A-Za-z0-9_-]+=[!-~]+(?:[ \t]+[A-Za-z0-9_-]+=[!-~]+)*");

    final String label;
    final String directorySuffix;
    final List<String> lines;

    private BridgeProfile(String label, String directorySuffix, List<String> lines) {
        this.label = label;
        this.directorySuffix = directorySuffix;
        this.lines = lines;
    }

    static BridgeProfile direct() {
        return new BridgeProfile("напрямую", "", Collections.emptyList());
    }

    static BridgeProfile snowflake() {
        return new BridgeProfile("Snowflake", "-snow", Collections.singletonList(SNOWFLAKE_LINE));
    }

    BridgeProfile forLatencySurvey() {
        return new BridgeProfile(label, directorySuffix + "-ping", lines);
    }

    static BridgeProfile singleCheck(String line) {
        List<String> parsed = parse(line);
        if (parsed.size() != 1) throw new IllegalArgumentException("Expected one bridge");
        return new BridgeProfile("проверка моста", "-probe", parsed);
    }

    static BridgeProfile custom(String input) {
        return custom(input, false);
    }

    static BridgeProfile custom(String input, boolean backup) {
        List<String> lines = parse(input);
        if (lines.isEmpty()) throw new IllegalArgumentException("Вставь хотя бы один мост.");
        // Preserve the original Tor state for the main profile and isolate the backup profile.
        return backup ? new BridgeProfile("запасные мосты", "-backup", lines)
                : new BridgeProfile("основные мосты", "-bridge", lines);
    }

    static List<String> parse(String text) {
        if (text.length() > 20_000) throw new IllegalArgumentException("Список мостов слишком длинный.");
        List<String> result = new ArrayList<>();
        String[] input = text.split("\\r?\\n|\\r");
        for (int i = 0; i < input.length; i++) {
            String line = input[i].trim();
            if (line.isEmpty() || line.startsWith("#")) continue;
            if (line.matches("(?i)^Bridge[ \\t]+.*")) line = line.substring(6).trim();
            String[] parts = line.split("[ \\t]+");
            int addressAt = 0;
            switch (parts[0].toLowerCase(Locale.ROOT)) {
                case "obfs4":
                case "webtunnel":
                case "snowflake":
                    parts[0] = parts[0].toLowerCase(Locale.ROOT);
                    addressAt = 1;
                    break;
                default:
                    break;
            }
            if (parts.length <= addressAt || !validEndpoint(parts[addressAt])) {
                throw new IllegalArgumentException("Мост в строке " + (i + 1) + " должен содержать адрес и порт.");
            }
            int next = addressAt + 1;
            if (next < parts.length && FINGERPRINT.matcher(parts[next]).matches()) next++;
            for (int j = next; j < parts.length; j++) {
                String option = parts[j];
                if (!ARGUMENT.matcher(option).matches() || option.contains("#") ||
                        option.contains("\\") || option.contains("\"") || option.contains("'")) {
                    throw new IllegalArgumentException("Проверь параметры моста в строке " + (i + 1) + ".");
                }
            }
            result.add(String.join(" ", parts));
        }
        return result;
    }

    static String importText(CharSequence input) {
        if (input == null || input.length() == 0) {
            throw new IllegalArgumentException("Скопируй ответ с мостами.");
        }
        if (input.length() > 64_000) {
            throw new IllegalArgumentException("Текст слишком длинный. Скопируй только ответ с мостами.");
        }
        String text = input.toString().replace('\u00a0', ' ');
        Set<String> bridges = new LinkedHashSet<>();
        StringBuilder candidate = new StringBuilder();
        for (String raw : text.split("\\R")) {
            String line = raw.trim().replaceFirst("^[>\\s`•-]+", "").replaceFirst("`+$", "").trim();
            if (candidate.length() > 0 && IMPORT_CONTINUATION.matcher(line).matches()) {
                candidate.append(' ').append(line);
                continue;
            }
            collectImportedBridge(bridges, candidate);
            if (IMPORT_LINE.matcher(line).matches()) candidate.append(line);
        }
        collectImportedBridge(bridges, candidate);
        if (!bridges.isEmpty()) return String.join("\n", custom(String.join("\n", bridges)).lines);
        try {
            return String.join("\n", new LinkedHashSet<>(custom(text).lines));
        } catch (IllegalArgumentException e) {
            throw new IllegalArgumentException("В тексте не найдено строк мостов.");
        }
    }

    private static void collectImportedBridge(Set<String> bridges, StringBuilder candidate) {
        if (candidate.length() == 0) return;
        try {
            bridges.addAll(parse(candidate.toString()));
        } catch (IllegalArgumentException ignored) {
            // A reply may contain unrelated lines alongside the bridge list.
        }
        candidate.setLength(0);
    }

    private static boolean validEndpoint(String endpoint) {
        Matcher match = ENDPOINT.matcher(endpoint);
        if (!match.matches()) return false;
        int port = Integer.parseInt(match.group(1));
        return port >= 1 && port <= 65535;
    }

    void appendTorrc(StringBuilder torrc, String binary) {
        if (lines.isEmpty()) return;
        torrc.append("UseBridges 1\n")
                .append("ClientTransportPlugin obfs4,snowflake,webtunnel exec ")
                .append(binary).append('\n');
        for (String line : lines) torrc.append("Bridge ").append(line).append('\n');
    }
}
