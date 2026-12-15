package net.torroutes;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.widget.ScrollView;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.LinkedHashMap;
import java.util.Locale;

final class Diagnostics {
    private static final int LIMIT = 160;
    private static final int REPEAT_INTERVAL_MS = 5_000;
    private static final ArrayDeque<String> events = new ArrayDeque<>(LIMIT);
    private static final LinkedHashMap<String, Long> lastSeen = new LinkedHashMap<>();
    private static final SimpleDateFormat clock = new SimpleDateFormat("HH:mm:ss", Locale.ROOT);
    private static int revision;

    private Diagnostics() {}

    // Callers pass fixed event labels or application-generated status. Never pass raw Tor,
    // relay, network or exception messages as those can contain bridge and destination details.
    static synchronized void event(String component, String message) {
        if (Traffic.privateMode) return;
        String entry = component + " · " + message;
        long now = SystemClock.elapsedRealtime();
        Long previous = lastSeen.get(entry);
        if (previous != null && now - previous < REPEAT_INTERVAL_MS) return;
        lastSeen.remove(entry);
        lastSeen.put(entry, now);
        if (lastSeen.size() > LIMIT) lastSeen.remove(lastSeen.keySet().iterator().next());
        if (events.size() == LIMIT) events.removeLast();
        events.addFirst(clock.format(new Date()) + "  " + entry);
        revision++;
    }

    static void failure(String component, String operation, Throwable error) {
        event(component, operation + " (" + error.getClass().getSimpleName() + ")");
    }

    private static synchronized String snapshot() {
        return String.join("\n", events);
    }

    static synchronized void clear() {
        events.clear();
        lastSeen.clear();
        revision++;
    }

    static void show(Activity activity) {
        TextView lines = new TextView(activity);
        lines.setHorizontalScrollBarEnabled(false);
        lines.setTextSize(13);
        lines.setTypeface(Typeface.MONOSPACE);
        lines.setTextIsSelectable(true);
        int padding = Math.round(18 * activity.getResources().getDisplayMetrics().density);
        lines.setPadding(padding, padding, padding, padding);
        ScrollView scroll = new ScrollView(activity);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setFillViewport(true);
        scroll.addView(lines);
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.logs))
                .setView(scroll)
                .setNeutralButton(activity.getString(R.string.logs_clear), null)
                .setNegativeButton(activity.getString(R.string.logs_copy), null)
                .setPositiveButton(activity.getString(R.string.close), null)
                .create();
        Handler handler = new Handler(Looper.getMainLooper());
        Runnable refresh = new Runnable() {
            private int shownRevision = -1;

            @Override public void run() {
                String text = null;
                synchronized (Diagnostics.class) {
                    if (shownRevision != revision) {
                        shownRevision = revision;
                        text = snapshot();
                    }
                }
                if (text != null) {
                    lines.setText(text.isEmpty() ? activity.getString(R.string.logs_empty) : text);
                    dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setEnabled(!text.isEmpty());
                }
                handler.postDelayed(this, 750);
            }
        };
        dialog.setOnDismissListener(window -> handler.removeCallbacks(refresh));
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener(view -> {
            clear();
            handler.removeCallbacks(refresh);
            refresh.run();
        });
        dialog.getButton(AlertDialog.BUTTON_NEGATIVE).setOnClickListener(view -> {
            ClipboardManager clipboard = activity.getSystemService(ClipboardManager.class);
            if (clipboard != null) clipboard.setPrimaryClip(ClipData.newPlainText(activity.getString(R.string.veil_name), snapshot()));
        });
        refresh.run();
    }
}
