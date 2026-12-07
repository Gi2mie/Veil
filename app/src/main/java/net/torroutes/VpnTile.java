package net.torroutes;

import android.app.PendingIntent;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.graphics.drawable.Icon;
import android.net.VpnService;
import android.os.Build;
import android.service.quicksettings.Tile;
import android.service.quicksettings.TileService;

import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

public final class VpnTile extends TileService {
    private static final String OPEN_VPN = "net.torroutes.OPEN_VPN_FROM_TILE";
    private static final String SETUP_TOKEN = "setup_token";
    private static final AtomicReference<String> pendingSetup = new AtomicReference<>();

    static boolean consumeSetup(Intent intent) {
        if (!OPEN_VPN.equals(intent.getAction())) return false;
        String token = pendingSetup.get();
        return token != null && token.equals(intent.getStringExtra(SETUP_TOKEN))
                && pendingSetup.compareAndSet(token, null);
    }

    static ComponentName component(Context context) {
        return new ComponentName(context, VpnTile.class);
    }

    static Icon icon(Context context) {
        return Icon.createWithResource(context, R.drawable.ic_tor_tile);
    }

    private final Runnable stateChanged = this::updateTile;

    @Override public void onTileAdded() {
        super.onTileAdded();
        updateTile();
    }

    @Override public void onStartListening() {
        super.onStartListening();
        Traffic.addVpnListener(stateChanged);
        updateTile();
    }

    @Override public void onStopListening() {
        Traffic.removeVpnListener(stateChanged);
        super.onStopListening();
    }

    @Override public void onDestroy() {
        Traffic.removeVpnListener(stateChanged);
        super.onDestroy();
    }

    private void updateTile() {
        Tile tile = getQsTile();
        if (tile == null) return;
        boolean active = Traffic.capturing;
        Context localized = AppLanguage.wrap(this);
        String status = Traffic.status;
        String summary = status.startsWith("Tor подключён") ? localized.getString(R.string.tor_online)
                : UiMessages.display(localized, status);
        tile.setIcon(icon(this));
        tile.setState(active ? Tile.STATE_ACTIVE : Tile.STATE_INACTIVE);
        String label = getString(R.string.veil_vpn);
        tile.setLabel(label);
        tile.setContentDescription(label + ". " + summary);
        tile.setSubtitle(summary);
        tile.updateTile();
    }

    @Override public void onClick() {
        super.onClick();
        if (isLocked()) unlockAndRun(this::toggle);
        else toggle();
    }

    private void toggle() {
        Intent vpn = new Intent(this, RouteVpn.class);
        if (Traffic.running) {
            try {
                startService(vpn.setAction(RouteVpn.STOP));
            } catch (IllegalStateException e) {
                stopService(vpn);
            }
            return;
        }
        if (!new Rules(this).hasRouteSettings() || VpnService.prepare(this) != null) {
            openForSetup();
            return;
        }
        try {
            startForegroundService(vpn.setAction(RouteVpn.START));
        } catch (IllegalStateException | SecurityException e) {
            openForSetup();
        }
    }

    @SuppressWarnings("deprecation")
    private void openForSetup() {
        String token = UUID.randomUUID().toString();
        pendingSetup.set(token);
        Intent open = new Intent(this, MainActivity.class).setAction(OPEN_VPN)
                .putExtra(SETUP_TOKEN, token)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (Build.VERSION.SDK_INT >= 34) {
            PendingIntent pending = PendingIntent.getActivity(this, 61, open,
                    PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
            startActivityAndCollapse(pending);
        } else {
            startActivityAndCollapse(open);
        }
    }
}
