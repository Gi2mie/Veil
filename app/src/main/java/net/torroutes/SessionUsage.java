package net.torroutes;

import android.os.SystemClock;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicLong;

/** Successfully relayed TCP payload only. No headers, Tor overhead or separate DNS requests. */
final class SessionUsage {
    static final class Totals {
        final String owner, label;
        long down, up;
        Totals(String owner, String label, long down, long up) {
            this.owner = owner;
            this.label = label;
            this.down = down;
            this.up = up;
        }
    }

    static final class Snapshot {
        final long time, down, up, epoch;
        final List<Totals> apps;
        Snapshot(long time, long down, long up, long epoch, List<Totals> apps) {
            this.time = time;
            this.down = down;
            this.up = up;
            this.epoch = epoch;
            this.apps = apps;
        }

        long perSecond(Snapshot before, boolean upload) {
            if (before == null || before.epoch != epoch || time <= before.time) return 0;
            long delta = upload ? up - before.up : down - before.down;
            return Math.max(0, Math.round(1000.0 * delta / (time - before.time)));
        }
    }

    private static final AtomicLong generations = new AtomicLong();
    private final Map<String, Totals> apps = new HashMap<>();
    private long epoch = generations.incrementAndGet(), down, up;
    private boolean enabled = true;

    synchronized void reset(boolean enabled) {
        this.enabled = enabled;
        epoch = generations.incrementAndGet();
        apps.clear();
        down = up = 0;
    }

    synchronized Snapshot snapshot(boolean details) {
        List<Totals> rows = new ArrayList<>(details ? apps.size() : 0);
        if (details) {
            for (Totals t : apps.values()) rows.add(new Totals(t.owner, t.label, t.down, t.up));
            rows.sort((a, b) -> Long.compare(b.down + b.up, a.down + a.up));
        }
        return new Snapshot(SystemClock.elapsedRealtime(), down, up, epoch, rows);
    }

    private synchronized void add(String owner, String label, boolean upload, int size) {
        if (!enabled || size <= 0) return;
        Totals t = apps.get(owner);
        if (t == null) {
            t = new Totals(owner, label, 0, 0);
            apps.put(owner, t);
        }
        if (upload) { up += size; t.up += size; }
        else { down += size; t.down += size; }
    }

    void transfer(InputStream in, OutputStream out, String owner, String label, boolean upload) throws IOException {
        byte[] buffer = new byte[16 * 1024];
        for (int n; (n = in.read(buffer)) != -1;) {
            out.write(buffer, 0, n);
            add(owner, label, upload, n);
        }
    }
}
