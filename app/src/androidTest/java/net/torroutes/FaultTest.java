package net.torroutes;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
import android.os.Bundle;
import android.os.ResultReceiver;
import android.os.SystemClock;
import java.lang.reflect.Field;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/**
 * Only in the separately signed test package. The process under test is the
 * Tor child owned by this Veil instance. Never stops the Android VPN service.
 */
public final class FaultTest extends Instrumentation {
    private static final String PROBE = "net.torroutes.veilprobe";
    private final StringBuilder results = new StringBuilder();
    private Activity main;

    @Override public void onCreate(Bundle options) {
        super.onCreate(options);
        start();
    }

    private static Object field(Object owner, String name) throws Exception {
        Class<?> type = owner instanceof Class ? (Class<?>) owner : owner.getClass();
        Field f = type.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(owner instanceof Class ? null : owner);
    }

    private void require(boolean condition, String what) {
        if (!condition) throw new AssertionError(what);
        results.append("OK ").append(what).append('\n');
    }

    private TorEngine waitOnline(TorEngine old) throws Exception {
        long end = SystemClock.elapsedRealtime() + 100_000;
        while (SystemClock.elapsedRealtime() < end) {
            Object service = field(RouteVpn.class, "runningService");
            Object session = service == null ? null : field(service, "active");
            TorEngine engine = session == null ? null : (TorEngine) field(session, "tor");
            if (engine != null && engine != old && Traffic.capturing && engine.networkReady()
                    && Traffic.onlineSince > 0) return engine;
            SystemClock.sleep(100);
        }
        throw new AssertionError("Tor did not reach ready state");
    }

    private boolean probe(boolean outage) throws Exception {
        CompletableFuture<Bundle> done = new CompletableFuture<>();
        ResultReceiver reply = new ResultReceiver(null) {
            @Override protected void onReceiveResult(int resultCode, Bundle result) { done.complete(result); }
        };
        Intent run = new Intent().setClassName(PROBE, PROBE + ".Probe")
                .putExtra("result", reply).putExtra("outage", outage);
        runOnMainSync(() -> main.startActivity(run));
        Bundle r = done.get(35, TimeUnit.SECONDS);
        results.append(outage ? "during outage " : "online ").append("vpn=").append(r.getBoolean("vpn"))
                .append(" dns=").append(r.getBoolean("dns")).append(" IPv4=").append(r.getInt("v4"))
                .append(" IPv6=").append(r.getInt("v6")).append(" ").append(r.getString("error", "")).append('\n');
        return r.getBoolean("ok");
    }

    @Override public void onStart() {
        boolean added = false;
        Rules rules = null;
        Context app = getTargetContext();
        Bundle report = new Bundle();
        int result = Activity.RESULT_CANCELED;
        try {
            require(VpnService.prepare(app) == null, "VPN permission already granted");
            rules = new Rules(app);
            require(!rules.routingState().apps.containsKey(PROBE) && rules.exitCountry(PROBE, true) == null,
                    "probe rule initially absent");
            require(rules.bridgeMode() != BridgeProfile.ORBOT, "using the built-in client");
            main = startActivitySync(new Intent(app, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            rules.setAppMode(PROBE, Rules.ALL);
            added = true;
            app.startForegroundService(new Intent(app, RouteVpn.class).setAction(RouteVpn.START));
            TorEngine first = waitOnline(null);
            require(RouteVpn.hasActiveRule(PROBE, true), "temporary probe included in the VPN");
            rules.setAppMode(PROBE, 0);
            added = false;
            require(probe(false), "Tor Project confirmed Tor over both DNS mappings");
            if (!Traffic.privateMode) {
                SessionUsage.Snapshot snapshot = Traffic.usage.snapshot(true);
                require(snapshot.apps.stream().anyMatch(t -> t.owner.equals(PROBE) && t.down > 0 && t.up > 0),
                        "bidirectional TCP payload counted for probe UID");
                require(Traffic.latest().stream().anyMatch(e -> e.owner.equals(PROBE) && e.tor
                        && e.explanation != null && e.explanation.reason == R.string.why_all),
                        "live route explanation based on the active full-app rule");
            }
            SystemClock.sleep(650);
            Process child = (Process) field(first, "daemon");
            child.destroyForcibly();
            require(child.waitFor(2, TimeUnit.SECONDS), "Tor child terminated");
            boolean blocked = probe(true);
            require(!first.running() && Traffic.capturing && Traffic.onlineSince == 0 && blocked,
                    "VPN stayed up and neither IP family completed a TLS handshake during outage");
            waitOnline(first);
            require(probe(false), "automatic recovery and Tor reconfirmed on both IP families");
            result = Activity.RESULT_OK;
        } catch (Throwable failure) {
            results.append("FAIL ").append(failure.getClass().getSimpleName());
            if (failure instanceof AssertionError) results.append(" ").append(failure.getMessage());
            for (StackTraceElement element : failure.getStackTrace()) {
                if (element.getClassName().equals(getClass().getName())) {
                    results.append(" line ").append(element.getLineNumber());
                    break;
                }
            }
        } finally {
            if (added) rules.setAppMode(PROBE, 0);
            report.putString("stream", "\n" + results);
            finish(result, report);
        }
    }
}
