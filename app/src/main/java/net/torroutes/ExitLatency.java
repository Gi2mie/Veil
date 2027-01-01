package net.torroutes;

import android.content.Context;
import android.os.SystemClock;

import java.io.Closeable;
import java.io.IOException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

final class ExitLatency {
    private static final long MAX_AGE_MS = 30 * 60_000;
    private static final Map<String, Sample> samples = new HashMap<>();
    private static final Executor surveys = Executors.newSingleThreadExecutor();

    private ExitLatency() {}

    private static final class Sample {
        final long millis;
        final long at;

        Sample(long millis, long at) {
            this.millis = millis;
            this.at = at;
        }
    }

    static synchronized void clear() { samples.clear(); }

    static synchronized void record(String country, long millis, long at) {
        if (Traffic.privateMode) return;
        String code = Rules.countryCode(country);
        if (code == null) return;
        Sample previous = samples.get(code);
        if (previous == null || previous.at <= at) samples.put(code, new Sample(Math.max(1, millis), at));
    }

    static synchronized Map<String, Long> snapshot() {
        long now = SystemClock.elapsedRealtime();
        samples.values().removeIf(sample -> now - sample.at >= MAX_AGE_MS);
        Map<String, Long> result = new HashMap<>();
        samples.forEach((country, sample) -> result.put(country, sample.millis));
        return result;
    }

    static final class Round {
        private String candidate;
        private long best = Long.MAX_VALUE;

        void sample(String country, long millis) {
            if (millis > 0 && millis < best) {
                best = millis;
                candidate = country;
            }
        }

        String winner(int completed, int total) {
            return total > 0 && completed == total ? candidate : null;
        }
    }

    static final class Survey implements Closeable, TorEngine.SocketRegistration {
        private final BooleanSupplier networkAvailable;
        private volatile boolean cancelled;
        volatile boolean done;
        volatile int completed;
        volatile int total;
        final Round round = new Round();
        private String winner;

        String fastest() {
            return done && !cancelled ? winner : null;
        }

        Survey(Context context, BridgeProfile profile, BooleanSupplier networkAvailable, Consumer<Survey> finished) {
            this.networkAvailable = networkAvailable;
            surveys.execute(() -> {
                run(context, profile);
                if (fastest() != null) finished.accept(this);
            });
        }

        private void run(Context context, BridgeProfile profile) {
            TorEngine engine = new TorEngine(context, profile.forLatencySurvey(), (text, ready) -> {}, () -> {});
            try {
                check();
                engine.start();
                long deadline = SystemClock.elapsedRealtime() + (profile.lines.isEmpty() ? 90_000 : 150_000);
                while (!engine.networkReady()) {
                    check();
                    if (SystemClock.elapsedRealtime() >= deadline)
                        throw new java.net.SocketTimeoutException("Exit survey bootstrap timeout");
                    SystemClock.sleep(200);
                }
                engine.measureExitCountries(this);
                check();
                winner = round.winner(completed, total);
            } catch (IOException | RuntimeException error) {
                if (!cancelled) Diagnostics.failure("Tor", "Замер задержки выходов", error);
            } finally {
                engine.close();
                try {
                    engine.awaitExit();
                } catch (IOException error) {
                    Diagnostics.failure("Tor", "Остановка замера выходов", error);
                }
                done = true;
            }
        }

        @Override public void opened(android.net.LocalSocket socket) throws IOException { check(); }

        @Override public void check() throws IOException {
            if (cancelled || !networkAvailable.getAsBoolean()) throw new IOException("Exit latency survey stopped");
        }

        @Override public void close() { cancelled = true; }
    }
}
