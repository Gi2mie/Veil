package net.torroutes;

import android.content.Context;

/** Built from the active session, even if the user has edited rules since connecting. */
final class RouteReason {
    final int reason;
    final String site, country;
    final boolean siteCountry;

    private RouteReason(int reason, String site, String country, boolean siteCountry) {
        this.reason = reason;
        this.site = site;
        this.country = country;
        this.siteCountry = siteCountry;
    }

    static RouteReason from(Rules.Route route, boolean unknown, int mode, String host) {
        String site = route.site;
        if (!route.tor) return new RouteReason(site == null ? R.string.why_direct : R.string.why_exception, site, null, false);
        if (host.endsWith(".onion")) return new RouteReason(R.string.why_onion, null, null, false);
        int reason = unknown ? R.string.why_unknown : site != null ? R.string.why_site
                : mode == Rules.ALL ? R.string.why_all : R.string.why_ip;
        return new RouteReason(reason, site, Rules.countryCode(route.country), site != null);
    }

    String describe(Context context) {
        String text = reason == R.string.why_site || reason == R.string.why_exception
                ? context.getString(reason, site) : context.getString(reason);
        if (reason == R.string.why_site && country == null) text += " " + context.getString(R.string.why_site_auto);
        if (country != null) {
            String label = ExitCountryPicker.label(context, country);
            text += " " + (siteCountry ? context.getString(R.string.why_site_country, site, label)
                    : context.getString(R.string.why_app_country, label));
        }
        return text;
    }
}
