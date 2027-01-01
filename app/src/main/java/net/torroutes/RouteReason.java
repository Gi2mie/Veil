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

    static RouteReason from(boolean tor, boolean unknown, int mode, String host, String site,
                            String appCode, String siteCode) {
        if (!tor) return new RouteReason(site == null ? R.string.why_direct : R.string.why_exception, site, null, false);
        if (host.endsWith(".onion")) return new RouteReason(R.string.why_onion, null, null, false);
        int reason = unknown ? R.string.why_unknown : mode == Rules.ALL ? R.string.why_all
                : site != null ? R.string.why_site : R.string.why_ip;
        return new RouteReason(reason, site, Rules.countryCode(siteCode != null ? siteCode : appCode),
                siteCode != null);
    }

    String describe(Context context) {
        String text = reason == R.string.why_site || reason == R.string.why_exception ? context.getString(reason, site) : context.getString(reason);
        if (country != null) {
            String label = ExitCountryPicker.label(context, country);
            text += " " + (siteCountry ? context.getString(R.string.why_site_country, site, label)
                    : context.getString(R.string.why_app_country, label));
        }
        return text;
    }
}
