package net.torroutes;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

/** Build the complete change before writing any preference. */
enum RuleBatch {
    ENABLE, REMOVE, COUNTRY;

    Rules.RoutingState edit(Rules.RoutingState before, Set<String> keys, boolean apps, String country) {
        if (keys.isEmpty() || (!apps && this == ENABLE)) throw new IllegalArgumentException();
        String code = Rules.countryCode(country);
        if (country != null && (this != COUNTRY || code == null)) throw new IllegalArgumentException();
        Map<String, Integer> modes = new LinkedHashMap<>(before.apps);
        Set<String> direct = new TreeSet<>(before.directSites);
        Set<String> domains = new TreeSet<>(before.domains);
        Map<String, String> byApp = new LinkedHashMap<>(before.countries.apps);
        Map<String, String> bySite = new LinkedHashMap<>(before.countries.sites);
        for (String key : keys) {
            if (apps) {
                if (!Rules.validPackageName(key) || Rules.isExcluded(key)) throw new IllegalArgumentException();
                if (this == REMOVE) modes.remove(key);
                else if (this == ENABLE || code != null) modes.put(key, Rules.ALL);
            } else {
                if (this == REMOVE && direct.remove(key)) continue;
                if (!domains.contains(key) || (this == COUNTRY && key.endsWith(".onion")))
                    throw new IllegalArgumentException();
                if (this == REMOVE) domains.remove(key);
            }
            if (this == ENABLE) continue;
            Map<String, String> countries = apps ? byApp : bySite;
            if (code == null) countries.remove(key);
            else countries.put(key, code);
        }
        return new Rules.RoutingState(modes, domains, new Rules.ExitCountries(byApp, bySite), direct);
    }
}
