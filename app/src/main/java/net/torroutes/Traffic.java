package net.torroutes;

import android.os.SystemClock;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

final class Traffic {
    static final class Entry {
        final String owner;
        final String app;
        final String host;
        final boolean tor;
        final String country;
        final String exitIp;
        final String message;
        final long time;

        Entry(String owner, String app, String host, boolean tor, String country, String exitIp, String message) {
            this.owner = owner;
            this.app = app;
            this.host = host;
            this.tor = tor;
            this.country = country;
            this.exitIp = exitIp;
            this.message = message;
            this.time = SystemClock.elapsedRealtime();
        }
    }

    static final class Latency {
        final String owner;
        final String host;
        final long millis;

        Latency(String owner, String host, long millis) {
            this.owner = owner;
            this.host = host;
            this.millis = millis;
        }
    }

    static volatile boolean running;
    static volatile boolean capturing;
    static volatile boolean canReconnect;
    static volatile String status = "Отключено";
    // VPN state changes and tile lifecycle callbacks are dispatched on the main thread.
    private static final Set<Runnable> vpnListeners = new LinkedHashSet<>();
    private static volatile int revision;
    private static final LinkedHashMap<String, Entry> entries = new LinkedHashMap<>(256);
    private static final LinkedHashMap<String, Latency> latencies = new LinkedHashMap<>(256);

    static void addVpnListener(Runnable listener) {
        vpnListeners.add(listener);
    }

    static void removeVpnListener(Runnable listener) {
        vpnListeners.remove(listener);
    }

    static void updateVpn(boolean started, boolean established, String message) {
        if (running == started && capturing == established && status.equals(message)) return;
        running = started;
        capturing = established;
        status = message;
        Diagnostics.event("VPN", message);
        for (Runnable listener : new ArrayList<>(vpnListeners)) listener.run();
    }

    static int revision() {
        return revision;
    }

    static synchronized void clear() {
        entries.clear();
        latencies.clear();
        revision++;
    }

    static synchronized void clearTorHistory() {
        boolean removed = entries.values().removeIf(entry -> entry.tor);
        if (!removed && latencies.isEmpty()) return;
        latencies.clear();
        revision++;
    }

    static synchronized void measure(String owner, String host, long millis) {
        String key = owner + "|" + host;
        latencies.remove(key);
        latencies.put(key, new Latency(owner, host, Math.max(1, millis)));
        if (latencies.size() > 240) latencies.remove(latencies.keySet().iterator().next());
    }

    static synchronized List<Latency> latestLatencies() {
        ArrayList<Latency> list = new ArrayList<>(latencies.values());
        Collections.reverse(list);
        return list;
    }

    static synchronized void put(Entry entry) {
        String key = entry.owner + "|" + entry.host + "|" + entry.tor;
        Entry previous = entries.get(key);
        if (previous != null && previous.exitIp != null && entry.exitIp == null
                && entry.time - previous.time < 30_000) {
            return;
        }
        if (previous != null && entry.time - previous.time < 2_000
                && Objects.equals(previous.country, entry.country)
                && Objects.equals(previous.exitIp, entry.exitIp)
                && Objects.equals(previous.message, entry.message)) return;
        if (previous != null) entries.remove(key);
        entries.put(key, entry);
        if (entries.size() > 240) entries.remove(entries.keySet().iterator().next());
        revision++;
    }

    static synchronized String rotate(Predicate<Entry> matches, Predicate<Latency> matchesLatency) {
        Entry previous = null;
        for (Entry entry : entries.values()) {
            if (entry.tor && entry.country != null && matches.test(entry)
                    && (previous == null || entry.time >= previous.time)) {
                previous = entry;
            }
        }
        entries.values().removeIf(entry -> entry.tor && matches.test(entry));
        latencies.values().removeIf(matchesLatency);
        revision++;
        return previous == null ? null : previous.country;
    }

    static synchronized List<Entry> latest() {
        ArrayList<Entry> list = new ArrayList<>(entries.values());
        Collections.reverse(list);
        return list;
    }
}
