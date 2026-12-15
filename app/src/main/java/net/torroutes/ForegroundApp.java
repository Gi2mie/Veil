package net.torroutes;

import android.app.AppOpsManager;
import android.app.KeyguardManager;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.Context;
import android.content.Intent;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;

import java.util.Objects;

final class ForegroundApp {
    private static final long INITIAL_LOOKBACK_MS = 12 * 60 * 60 * 1_000L;
    private static final long EVENT_OVERLAP_MS = 2_000;

    static final class State {
        private static final State INACTIVE = new State(null, false);
        private static final State NEEDS_ACCESS = new State(null, true);

        final String packageName;
        final boolean needsAccess;

        private State(String packageName, boolean needsAccess) {
            this.packageName = packageName;
            this.needsAccess = needsAccess;
        }
    }

    private final String ownPackage;
    private final AppOpsManager appOps;
    private final KeyguardManager keyguard;
    private final PowerManager power;
    private final UsageStatsManager usage;
    private long scannedUntil;
    private String packageName;
    private String activity;

    ForegroundApp(Context context) {
        ownPackage = context.getPackageName();
        appOps = context.getSystemService(AppOpsManager.class);
        keyguard = context.getSystemService(KeyguardManager.class);
        power = context.getSystemService(PowerManager.class);
        usage = context.getSystemService(UsageStatsManager.class);
    }

    static Intent usageAccessIntent() {
        return new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS);
    }

    State read() {
        if (usage == null || appOps == null || keyguard == null || power == null) return State.INACTIVE;
        try {
            if (appOps.unsafeCheckOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), ownPackage)
                    != AppOpsManager.MODE_ALLOWED) {
                reset();
                return State.NEEDS_ACCESS;
            }
            if (!power.isInteractive() || keyguard.isKeyguardLocked()) return State.INACTIVE;

            long now = System.currentTimeMillis();
            if (now < scannedUntil || now - scannedUntil > INITIAL_LOOKBACK_MS) reset();
            if (now > scannedUntil) {
                long begin = scannedUntil == 0 ? now - INITIAL_LOOKBACK_MS : scannedUntil - EVENT_OVERLAP_MS;
                UsageEvents events = usage.queryEvents(begin, now);
                if (events == null) {
                    reset();
                    return State.INACTIVE;
                }
                UsageEvents.Event event = new UsageEvents.Event();
                while (events.getNextEvent(event)) {
                    int type = event.getEventType();
                    if (type == UsageEvents.Event.ACTIVITY_RESUMED) {
                        packageName = event.getPackageName();
                        activity = event.getClassName();
                    } else if ((type == UsageEvents.Event.ACTIVITY_PAUSED || type == UsageEvents.Event.ACTIVITY_STOPPED)
                            && Objects.equals(packageName, event.getPackageName())
                            && Objects.equals(activity, event.getClassName())) {
                        packageName = null;
                        activity = null;
                    }
                }
                scannedUntil = now;
            }
            return packageName == null ? State.INACTIVE : new State(packageName, false);
        } catch (SecurityException e) {
            reset();
            return State.NEEDS_ACCESS;
        }
    }

    private void reset() {
        scannedUntil = 0;
        packageName = null;
        activity = null;
    }
}
