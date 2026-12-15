package net.torroutes;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Base64;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.FileVisitResult;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.concurrent.Executors;

/** Sequential single-bridge Tor bootstraps. This never reconfigures the user's running VPN. */
final class BridgeCheck {
    private static final Executor WORK = Executors.newSingleThreadExecutor();
    private static final String STORE = "bridge_checks";
    private final Handler main = new Handler(Looper.getMainLooper());
    private final Context app;
    private volatile boolean cancelled;

    interface Update { void show(int position, int message); }

    BridgeCheck(Context context) { app = context.getApplicationContext(); }

    static String id(String line) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(line.getBytes(StandardCharsets.UTF_8));
            return Base64.encodeToString(hash, Base64.NO_WRAP | Base64.URL_SAFE);
        } catch (NoSuchAlgorithmException impossible) { throw new AssertionError(impossible); }
    }

    static long last(Context context, String line) {
        if (Traffic.privateMode) return 0;
        return context.getSharedPreferences(STORE, Context.MODE_PRIVATE).getLong(id(line), 0);
    }

    static synchronized void remember(Context context, String line) {
        if (Traffic.privateMode) return;
        SharedPreferences history = context.getSharedPreferences(STORE, Context.MODE_PRIVATE);
        String key = id(line);
        SharedPreferences.Editor editor = history.edit();
        if (!history.contains(key)) {
            Map<String, ?> dates = history.getAll();
            if (dates.size() >= 256) {
                String oldest = null;
                long min = Long.MAX_VALUE;
                for (Map.Entry<String, ?> entry : dates.entrySet()) {
                    long time = (Long) entry.getValue();
                    if (time < min) { oldest = entry.getKey(); min = time; }
                }
                if (oldest != null) editor.remove(oldest);
            }
        }
        editor.putLong(key, System.currentTimeMillis()).apply();
    }

    void start(List<String> lines, int only, Update update, Runnable done) {
        WORK.execute(() -> {
            try {
                for (int i = 0; i < lines.size() && !cancelled; i++) {
                    if (only >= 0 && only != i) continue;
                    final int row = i;
                    String line = lines.get(row);
                    post(() -> update.show(row, R.string.bridge_working));
                    int result = tryOne(line);
                    if (result == R.string.bridge_ok && !cancelled) remember(app, line);
                    post(() -> update.show(row, result));
                }
            } finally { post(done); }
        });
    }

    void cancel() { cancelled = true; }

    private void post(Runnable run) { main.post(() -> { if (!cancelled) run.run(); }); }

    private int tryOne(String line) {
        File root = null;
        TorEngine engine = null;
        try {
            root = Files.createTempDirectory(app.getCacheDir().toPath(), "vc").toFile();
            engine = new TorEngine(app, BridgeProfile.singleCheck(line), (text, ready) -> {}, () -> {}, null, root);
            if (cancelled) return R.string.bridge_inconclusive;
            engine.start();
            long end = SystemClock.elapsedRealtime() + (line.startsWith("snowflake ") ? 150_000 : 90_000);
            while (!cancelled && engine.running() && SystemClock.elapsedRealtime() < end) {
                if (engine.networkReady()) return R.string.bridge_ok;
                SystemClock.sleep(250);
            }
        } catch (IOException | RuntimeException failure) {
            if (!cancelled) Diagnostics.failure("Tor", "Проверка моста", failure);
        } finally {
            if (engine != null) engine.close();
            try {
                if (engine != null) engine.awaitExit();
                if (root != null) removeProbe(root.toPath());
            } catch (IOException failure) {
                Diagnostics.failure("Tor", "Завершение проверки моста", failure);
            }
        }
        return R.string.bridge_inconclusive;
    }

    private static void removeProbe(Path dir) throws IOException {
        Files.walkFileTree(dir, new SimpleFileVisitor<Path>() {
            @Override public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.deleteIfExists(file);
                return FileVisitResult.CONTINUE;
            }
            @Override public FileVisitResult postVisitDirectory(Path path, IOException error) throws IOException {
                if (error != null) throw error;
                Files.deleteIfExists(path);
                return FileVisitResult.CONTINUE;
            }
        });
    }
}
