package net.torroutes;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;

final class ConnectionCheck {
    static final class Result {
        final String vpn;
        final String tor;
        final String request;

        Result(String vpn, String tor, String request) {
            this.vpn = vpn;
            this.tor = tor;
            this.request = request;
        }

        String text(Context context) {
            return context.getString(R.string.check_result, UiMessages.display(context, vpn),
                    UiMessages.display(context, tor), UiMessages.display(context, request));
        }
    }

    private ConnectionCheck() {}

    static void show(Activity activity) {
        AlertDialog dialog = new AlertDialog.Builder(activity)
                .setTitle(activity.getString(R.string.check_title))
                .setMessage(activity.getString(R.string.check_wait))
                .setPositiveButton(activity.getString(R.string.close), null)
                .show();
        RouteVpn.checkConnection().thenAccept(result -> activity.runOnUiThread(() -> {
            if (dialog.isShowing() && !activity.isFinishing()) dialog.setMessage(result.text(activity));
        }));
    }
}
