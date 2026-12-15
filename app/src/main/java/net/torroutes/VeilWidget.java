package net.torroutes;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.net.VpnService;
import android.widget.RemoteViews;
import android.widget.Toast;

public final class VeilWidget extends AppWidgetProvider {
    private static final String CONNECT = "net.torroutes.widget.CONNECT";
    private static final String STOP = "net.torroutes.widget.STOP";

    static ComponentName component(Context context) {
        return new ComponentName(context, VeilWidget.class);
    }

    static RemoteViews views(Context original, boolean interactive) {
        Context context = AppLanguage.wrap(original);
        VeilTheme theme = VeilTheme.read(context);
        RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.veil_widget);
        boolean running = Traffic.running;
        boolean ready = running && Traffic.capturing && Traffic.onlineSince > 0;
        int value = ConnectProgress.percent(Traffic.status);
        String label = !running ? context.getString(R.string.vpn_off)
                : ready ? context.getString(R.string.tor_online)
                : RouteVpn.captureFailed() ? context.getString(R.string.capture_failure)
                : value >= 0 ? "Tor · " + value + "%" : UiMessages.display(context, Traffic.status);
        views.setInt(R.id.widget_root, "setBackgroundResource", theme.light ? R.drawable.widget_light : R.drawable.widget_dark);
        views.setInt(R.id.widget_mark, "setColorFilter", theme.accent);
        views.setTextColor(R.id.widget_name, theme.text);
        views.setTextColor(R.id.widget_state, ready ? theme.positive : theme.accent);
        views.setTextViewText(R.id.widget_state, label);
        views.setInt(R.id.widget_switch, "setBackgroundResource", ready ? R.drawable.widget_online : R.drawable.widget_button);
        views.setContentDescription(R.id.widget_switch, context.getString(running ? R.string.vpn_disconnect : R.string.home_connect));
        if (!interactive) return views;
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        Intent launch = new Intent(context, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent open = PendingIntent.getActivity(context, 91, launch, flags);
        views.setOnClickPendingIntent(R.id.widget_root, open);
        Intent command = new Intent(context, VeilWidget.class).setAction(running ? STOP : CONNECT);
        boolean setup = !running && (!new Rules(context).hasRouteSettings() || VpnService.prepare(context) != null);
        views.setOnClickPendingIntent(R.id.widget_switch, setup ? open :
                PendingIntent.getBroadcast(context, 92, command, flags));
        return views;
    }

    static void refresh(Context context) {
        try {
            AppWidgetManager manager = context.getSystemService(AppWidgetManager.class);
            if (manager == null) return;
            int[] ids = manager.getAppWidgetIds(component(context));
            if (ids.length > 0) manager.updateAppWidget(ids, views(context, true));
        } catch (RuntimeException e) {
            Diagnostics.failure("Veil", "Обновление виджета", e);
        }
    }

    @Override public void onUpdate(Context context, AppWidgetManager manager, int[] ids) { refresh(context); }

    @Override public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)) { refresh(context); return; }
        if (!CONNECT.equals(action) && !STOP.equals(action)) {
            super.onReceive(context, intent);
            return;
        }
        try {
            if (STOP.equals(action) && Traffic.running) {
                context.startService(new Intent(context, RouteVpn.class).setAction(RouteVpn.STOP));
            } else if (CONNECT.equals(action) && !Traffic.running) {
                if (new Rules(context).hasRouteSettings() && VpnService.prepare(context) == null) {
                    context.startForegroundService(new Intent(context, RouteVpn.class).setAction(RouteVpn.START));
                } else {
                    Toast.makeText(context, R.string.widget_setup, Toast.LENGTH_SHORT).show();
                }
            }
        } catch (IllegalStateException | SecurityException e) {
            Toast.makeText(context, R.string.widget_setup, Toast.LENGTH_SHORT).show();
        }
        refresh(context);
    }
}
