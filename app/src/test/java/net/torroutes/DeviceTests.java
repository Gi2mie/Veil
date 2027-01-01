package net.torroutes;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;
import org.json.JSONException;

/** Runs in a separate ART process on a device, without reading any app data. */
public final class DeviceTests {
    private static int count;

    private static void check(boolean ok, String description) {
        if (!ok) throw new AssertionError(description);
        System.out.println("ok " + (++count) + " - " + description);
    }

    private interface CheckedOperation { void run() throws Exception; }

    private static void rejected(CheckedOperation operation, String description) throws Exception {
        try {
            operation.run();
            throw new AssertionError(description);
        } catch (GeneralSecurityException | IOException | JSONException expected) {
            check(true, description);
        }
    }

    private static void backupTests(SettingsBackup example) throws Exception {
        Rules.BridgeSettings bridges = new Rules.BridgeSettings(BridgeProfile.CUSTOM, 0,
                "obfs4 192.0.2.1:9", "obfs4 192.0.2.2:9", true);
        SettingsBackup source = new SettingsBackup(example.apps, example.sites, bridges, false, example.exitCountries);
        char[] password = "Тестовый пароль 19".toCharArray();
        byte[] plain = BackupFile.save(source, false, null);
        String json = new String(plain, StandardCharsets.UTF_8);
        check(!BackupFile.encrypted(plain) && !json.contains("bridges") && !json.contains("bridgeProfiles")
                && !json.contains("192.0.2.") && !json.contains("method"), "plain export excludes connection data");
        SettingsBackup rules = SettingsBackup.parse(plain);
        check(rules.bridges == null && rules.apps.equals(example.apps) && rules.sites.equals(example.sites)
                && rules.exitCountries.sites.equals(example.exitCountries.sites), "rules-only restore preserves bridge state");
        rejected(() -> BackupFile.save(source, true, null), "no plain export with private bridges");
        rejected(() -> BackupFile.save(source, true, "short".toCharArray()), "password policy");
        byte[] protectedFile = BackupFile.save(source, true, password);
        check(BackupFile.encrypted(protectedFile) && !new String(protectedFile, StandardCharsets.ISO_8859_1)
                .contains(bridges.primary), "encrypted file does not expose private profiles");
        check(!Arrays.equals(protectedFile, BackupFile.save(source, true, password)), "fresh salt and nonce");
        SettingsBackup roundTrip = BackupFile.unlock(protectedFile, password);
        check(roundTrip.bridges.primary.equals(bridges.primary) && roundTrip.bridges.backup.equals(bridges.backup)
                && roundTrip.bridges.mode == BridgeProfile.CUSTOM && roundTrip.apps.equals(source.apps),
                "encrypted Unicode password and both profiles round trip");
        check(!roundTrip.bridges.fallback, "import cannot grant automatic switching");
        check(BackupFile.unlock(BackupFile.save(source, false, password), password).bridges == null,
                "encrypted rules-only export excludes profiles");
        rejected(() -> BackupFile.unlock(protectedFile, "wrong password".toCharArray()), "incorrect password rejected");
        byte[] altered = protectedFile.clone();
        altered[altered.length - 1] ^= 1;
        rejected(() -> BackupFile.unlock(altered, password), "bad tag rejected");
        byte[] changed = protectedFile.clone();
        changed[10] ^= 1;
        rejected(() -> BackupFile.unlock(changed, password), "altered salt rejected");
        rejected(() -> BackupFile.unlock(Arrays.copyOf(protectedFile, 40), password), "truncated backup rejected");
        rejected(() -> SettingsBackup.readFile(new ByteArrayInputStream(new byte[SettingsBackup.MAX_BYTES + 64])),
                "oversized backup rejected");
        rejected(() -> SettingsBackup.parse(new byte[]{(byte) 0xff}), "bad UTF-8 rejected");
        SettingsBackup legacy = SettingsBackup.decode("{\"format\":1,\"apps\":{},\"sites\":[],"
                + "\"method\":2,\"bridges\":\"obfs4 192.0.2.1:9\",\"autoBrowser\":false}");
        check(legacy.bridges.primary.equals(bridges.primary), "legacy single-profile JSON");
    }

    private static void recoveryTests() {
        String main = "obfs4 192.0.2.1:9", other = "obfs4 192.0.2.2:9";
        Rules.BridgeSettings settings = new Rules.BridgeSettings(BridgeProfile.CUSTOM, 0, main, other, true);
        RecoveryPlan attempt = new RecoveryPlan(settings);
        check(attempt.deadlineSeconds() == 90 && attempt.retrySeconds(true, false) == 0, "stalled bridge deadline");
        check(attempt.retry(false).profile == 1 && attempt.retry(false).bridge().lines.contains(other),
                "opt-in selects backup bridges");
        check(attempt.retry(false).retry(false).bridge().lines.contains(main), "two failing profiles alternate");
        check(settings.active == 0 && attempt.retry(false).selected == settings, "saved preference unaffected");
        Rules.BridgeSettings noConsent = new Rules.BridgeSettings(BridgeProfile.CUSTOM, 0, main, other);
        check(new RecoveryPlan(noConsent).retry(false).profile == 0 && !attempt.unchanged(noConsent),
                "revoked consent invalidates pending switch");
        check(!new Rules.BridgeSettings(BridgeProfile.CUSTOM, 0, main, "", true).fallback, "missing spare is disabled");
        check(!new Rules.BridgeSettings(BridgeProfile.CUSTOM, 0, main, main, true).fallback, "identical lists disabled");
        check(new RecoveryPlan(new Rules.BridgeSettings(BridgeProfile.CUSTOM, 1, main, other)).retry(false)
                .bridge().lines.contains(other), "manual backup stays selected");
        for (int delay : new int[]{3, 8, 20, 45, 90, 90}) {
            check(attempt.retrySeconds(false, false) == delay, "retry delay " + delay);
            attempt = attempt.retry(false);
        }
        check(attempt.retrySeconds(false, true) == 3, "stable connection resets backoff");
        RecoveryPlan auto = new RecoveryPlan(new Rules.BridgeSettings(BridgeProfile.AUTO, 0, main, other));
        check(auto.deadlineSeconds() == 22 && auto.retry(false).snowflake, "automatic mode still selects Snowflake");
        check(!new RecoveryPlan(new Rules.BridgeSettings(BridgeProfile.DIRECT, 0, main, other)).retry(false).snowflake,
                "direct mode stays direct");
        check(RouteProblem.opening(new SocketTimeoutException()) == RouteProblem.TIMEOUT, "timeout advice");
        check(RouteProblem.opening(new TorEngine.SocksFailure(5)) == RouteProblem.REFUSED, "refusal advice");
        check(RouteProblem.opening(new TorEngine.SocksFailure(4)) == RouteProblem.UNREACHABLE, "unreachable advice");
        check(RouteProblem.opening(new TorEngine.ExitCountryFailure()) == RouteProblem.COUNTRY, "country advice");
        check(RouteProblem.opening(new ExternalTor.ProxyUnavailable(new IOException())) == RouteProblem.ORBOT,
                "Orbot advice");
        check(RouteProblem.opening(new IOException("private data")) == RouteProblem.UNKNOWN, "no raw exception in UI");
    }

    private static void featureTests(SettingsBackup settings) throws Exception {
        SessionUsage meter = new SessionUsage();
        byte[] data = new byte[33000];
        java.io.ByteArrayOutputStream sent = new java.io.ByteArrayOutputStream();
        meter.transfer(new ByteArrayInputStream(data), sent, "one", "One", false);
        meter.transfer(new ByteArrayInputStream(new byte[100]), sent, "two", "Two", true);
        meter.transfer(new ByteArrayInputStream(new byte[500]), sent, "one", "One", true);
        SessionUsage.Snapshot amounts = meter.snapshot(true);
        check(sent.size() == 33600 && amounts.up == 600 && amounts.down == 33000, "TCP payload in both directions");
        check(amounts.apps.size() == 2 && amounts.apps.get(0).up == 500 && amounts.apps.get(1).up == 100,
                "separate app counters sorted by volume");
        try {
            meter.transfer(new ByteArrayInputStream(data), new java.io.OutputStream() {
                @Override public void write(int value) throws IOException { throw new IOException(); }
            }, "two", "Two", false);
            throw new AssertionError("write succeeded unexpectedly");
        } catch (IOException expected) {
            check(meter.snapshot(false).down == 33000, "failed transfers excluded");
        }
        SessionUsage.Snapshot start = new SessionUsage.Snapshot(100, 3000, 100, 0, null);
        SessionUsage.Snapshot end = new SessionUsage.Snapshot(1600, 6000, 1600, 0, null);
        check(end.perSecond(start, false) == 2000 && end.perSecond(start, true) == 1000, "speed uses real elapsed time");
        check(start.perSecond(end, true) == 0 && end.perSecond(null, true) == 0, "speed startup and time reversal");
        meter.reset(false);
        meter.transfer(new ByteArrayInputStream(data), sent, "one", "One", true);
        check(meter.snapshot(true).apps.isEmpty() && meter.snapshot(false).up == 0, "disabled meter retains no app data");
        check(amounts.apps.get(0).down == 33000, "usage snapshot is isolated");

        Rules.RoutingState route = new Rules.RoutingState(settings.apps, settings.sites, settings.exitCountries);
        Rules.Route unmatched = route.route(Rules.DOMAINS, "other.net", false, "DE");
        check(!unmatched.tor && unmatched.country == null, "unmatched site uses direct route without exit override");
        Rules.Route all = route.route(Rules.ALL, "other.net", false, "NL");
        Rules.Route onion = route.route(Rules.DOMAINS, "name.onion", false, "DE");
        check(all.tor && route.route(Rules.DOMAINS, "", false, null).tor && onion.tor,
                "full rule, unknown IP and onion stay on Tor");
        Rules.Route fixed = route.route(Rules.DOMAINS, "m.example.org", false, "NL");
        RouteReason domain = RouteReason.from(fixed, false, Rules.DOMAINS, "m.example.org");
        check(fixed.tor && domain.reason == R.string.why_site && "example.org".equals(domain.site)
                && domain.siteCountry && "DE".equals(domain.country), "explain domain and country precedence");
        RouteReason whyAll = RouteReason.from(all, false, Rules.ALL, "other.net");
        check(whyAll.reason == R.string.why_all && !whyAll.siteCountry && "NL".equals(whyAll.country),
                "unmatched domain keeps app country");
        Rules.Route auto = route.route(Rules.ALL, "sub.docs.example.org", false, "NL");
        RouteReason whyAuto = RouteReason.from(auto, false, Rules.ALL, "sub.docs.example.org");
        check(auto.tor && auto.country == null && "docs.example.org".equals(auto.site)
                && whyAuto.reason == R.string.why_site && whyAuto.country == null,
                "site Auto overrides both parent domain and full app country");
        check(RouteReason.from(route.route(Rules.ALL, "", true, null), true, Rules.ALL, "1.1.1.1").reason
                == R.string.why_unknown, "explain unidentified app");
        check(onion.country == null, "onion service ignores exit country");
        String first = "obfs4 192.0.2.1:9", other = "obfs4 192.0.2.2:9";
        check(BridgeProfile.singleCheck(first).lines.equals(Collections.singletonList(first)), "single bridge isolated");
        try {
            BridgeProfile.singleCheck(first + "\n" + other);
            throw new AssertionError("combined bridge test accepted");
        } catch (IllegalArgumentException expected) { check(true, "single test rejects multiple entries"); }
        check(!BridgeCheck.id(first).equals(BridgeCheck.id(other)) && !BridgeCheck.id(first).contains("192.0."),
                "last success uses separate opaque identifiers");
        check(!LocalProfiles.valid(" ") && !LocalProfiles.valid("a\nb") && LocalProfiles.valid("Поездка"),
                "profile name validation");
        javax.crypto.SecretKey key = new javax.crypto.spec.SecretKeySpec(new byte[32], "AES");
        byte[] blob = LocalProfiles.seal(key, "Home", settings);
        SettingsBackup decoded = LocalProfiles.open(key, "Home", blob);
        check(decoded.apps.equals(settings.apps) && decoded.sites.equals(settings.sites)
                && decoded.exitCountries.sites.equals(settings.exitCountries.sites)
                && decoded.bridges.primary.equals(settings.bridges.primary), "encrypted local profile round trip");
        rejected(() -> LocalProfiles.open(key, "Other", blob), "profile name authenticated");
        blob[blob.length - 1] ^= 1;
        rejected(() -> LocalProfiles.open(key, "Home", blob), "corrupt local profile rejected");
        Traffic.put(new Traffic.Entry("one", "One", "example.org", true, null, null, null));
        Traffic.measure("one", "example.org", 50);
        Traffic.setPrivate(true);
        check(Traffic.latest().isEmpty() && Traffic.latestLatencies().isEmpty(), "privacy clears history");
        Traffic.put(new Traffic.Entry("one", "One", "example.org", true, null, null, null));
        Traffic.measure("one", "example.org", 30);
        ExitLatency.record("DE", 15, android.os.SystemClock.elapsedRealtime());
        Traffic.beginSession();
        Traffic.usage.transfer(new ByteArrayInputStream(data), sent, "one", "One", false);
        check(Traffic.latest().isEmpty() && Traffic.latestLatencies().isEmpty()
                && ExitLatency.snapshot().isEmpty() && Traffic.usage.snapshot(true).apps.isEmpty(),
                "privacy prevents history, exit measurements and statistics after restart");
        Traffic.setPrivate(false);
        Traffic.measure("one", "example.org", 10);
        check(Traffic.latestLatency("one") == 10, "recording resumes from a clean state");
        Traffic.clear();
    }

    private static void interfaceTests(Rules.RoutingState state) throws Exception {
        check(ConnectProgress.percent("Tor · основные мосты · 71%") == 71, "real bootstrap percentage");
        check(ConnectProgress.percent("Tor · Snowflake · 0%") == 0, "new connection starts at zero");
        check(ConnectProgress.percent("Tor подключён · Orbot") == 100, "ready is complete");
        check(ConnectProgress.percent("Tor · Snowflake · 111%") == -1
                && ConnectProgress.percent("Повтор Tor через 3 с") == -1
                && ConnectProgress.percent("Смена сети · восстанавливаем Tor…") == -1, "no fictitious progress");
        int dark = android.content.res.Configuration.UI_MODE_NIGHT_YES;
        int light = android.content.res.Configuration.UI_MODE_NIGHT_NO;
        check(VeilTheme.isLight(VeilTheme.SYSTEM, light) && !VeilTheme.isLight(VeilTheme.SYSTEM, dark),
                "follow both system themes");
        check(!VeilTheme.isLight(VeilTheme.DUSK, light) && VeilTheme.isLight(VeilTheme.VEIL, dark),
                "explicit theme overrides Android");
        Set<String> apps = new HashSet<>(Arrays.asList("com.reader", "com.browser"));
        Rules.RoutingState all = RuleBatch.ENABLE.edit(state, apps, true, null);
        check(all.apps.size() == 3 && all.apps.get("com.browser") == Rules.ALL, "bulk enable apps");
        Rules.RoutingState country = RuleBatch.COUNTRY.edit(state, apps, true, "de");
        check("DE".equals(country.countries.forApp("com.reader")) && country.apps.get("com.browser") == Rules.ALL,
                "bulk country enables Tor");
        check(RuleBatch.COUNTRY.edit(country, apps, true, null).equals(all), "auto clears only chosen app countries");
        check(RuleBatch.REMOVE.edit(country, apps, true, null).equals(state), "bulk remove apps and country overrides");
        Rules.RoutingState sites = RuleBatch.COUNTRY.edit(state, state.domains, false, "NL");
        check("NL".equals(sites.countries.forSite("docs.example.org"))
                && "NL".equals(sites.countries.forSite("example.org")), "bulk site exits");
        Rules.RoutingState removed = RuleBatch.REMOVE.edit(sites, sites.domains, false, null);
        check(removed.domains.isEmpty() && removed.countries.sites.isEmpty() && removed.apps.equals(state.apps),
                "bulk removal preserves unrelated rules");
        for (String invalid : new String[]{"net.torroutes.app.test", "bad package", Rules.TOR_BROWSER}) {
            try {
                RuleBatch.ENABLE.edit(state, new HashSet<>(Arrays.asList("com.ok", invalid)), true, null);
                throw new AssertionError("invalid application in batch");
            } catch (IllegalArgumentException expected) {
                check(!state.apps.containsKey("com.ok"), "invalid batch makes no partial changes");
            }
        }
        try {
            Rules.RoutingState hidden = new Rules.RoutingState(state.apps, Collections.singleton("hidden.onion"), state.countries);
            RuleBatch.COUNTRY.edit(hidden, hidden.domains, false, "DE");
            throw new AssertionError("onion country accepted");
        } catch (IllegalArgumentException expected) { check(true, "onion exit blocked in group"); }

        String json = "[{\"tag_name\":\"v1.2.3\"},{\"tag_name\":\"v1.10.0\",\"prerelease\":true},"
                + "{\"tag_name\":\"v5.0.0\",\"draft\":true},{\"tag_name\":\"v1.3.2\"}]";
        check(ReleaseCheck.latest(json, "1.2.3", true).version.equals("v1.10.0"), "test package includes previews");
        check(ReleaseCheck.latest(json, "1.2.3", false).version.equals("v1.3.2"), "regular package skips previews");
        check(!ReleaseCheck.latest(json, "1.10.0", true).newer && !ReleaseCheck.latest(json, "2.0", true).newer,
                "never offer equal version or downgrade");
        check(ReleaseCheck.latest("[]", "1.2.3", true) == null, "no release response");
        check(ReleaseCheck.number("v1.10") > ReleaseCheck.number("1.9.99")
                && ReleaseCheck.number("v1.2.3-other") == -1 && ReleaseCheck.number("99999999.0.0") < 0,
                "numeric version ordering and tag validation");
        String ok = "HTTP/1.1 200 OK\r\n";
        check("[]".equals(response(ok + "Content-Length: 2\r\n\r\n[]")), "fixed GitHub response");
        check("[]".equals(response(ok + "Transfer-Encoding: chunked\r\n\r\n1\r\n[\r\n1\r\n]\r\n0\r\n\r\n")),
                "chunked GitHub response");
        rejected(() -> response(ok + "Content-Length: 3\r\n\r\n[]"), "reject truncated update result");
        rejected(() -> response(ok + "Content-Length: 1500000\r\n\r\n"), "reject oversized update result");
        rejected(() -> response("HTTP/1.1 302 Redirect\r\nLocation: http://example.org\r\n\r\n"), "no update redirects");
        rejected(() -> response("HTTP/1.1 429 Limited\r\n\r\n"), "rate limit not reported as up to date");
    }

    private static String response(String data) throws IOException {
        return ReleaseCheck.http(new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)));
    }

    private static void noticeTests() throws Exception {
        NoticeCatalog.Entry entry = new NoticeCatalog.Entry("TOr\t0.4.9.17\ttor.txt,tor-android.txt");
        check(entry.matches(" tor ") && entry.matches("0.4.9") && entry.matches(""), "notice search by name or version");
        check(!entry.matches("missing") && entry.files.length == 2, "unrelated search hides a multi-file notice");
        rejected(() -> new NoticeCatalog.Entry("x\t1\t../other.txt"), "invalid notice path");
        rejected(() -> new NoticeCatalog.Entry("x\t1\tfile.txt,"), "empty notice path");
        rejected(() -> new NoticeCatalog.Entry("bad row"), "malformed notice row");
        java.util.List<String> chunks = new java.util.ArrayList<>();
        StringBuilder original = new StringBuilder();
        for (int i = 0; i < 9800; ++i) original.append("© Tor™ · ").append(i).append(" · license text\n\n");
        NoticeCatalog.splitText(new java.io.BufferedReader(new java.io.StringReader(original.toString())), chunks);
        check(chunks.size() > 100 && String.join("", chunks).equals(original.toString()), "long UTF-8 notices keep every line");
        rejected(() -> NoticeCatalog.splitText(new java.io.BufferedReader(new java.io.StringReader("")), chunks),
                "empty license document");
    }

    private static void updateTests(Rules.RoutingState state) throws Exception {
        String host = "private.example.org";
        Set<String> direct = Collections.singleton(host);
        Rules.RoutingState rules = new Rules.RoutingState(state.apps, state.domains, state.countries, direct);
        check(!rules.equals(state) && !rules.route(Rules.ALL, host, false, "NL").tor
                && !rules.route(Rules.DOMAINS, host, false, null).tor, "exception beats both Tor rules");
        String sub = "cdn.sub." + host;
        Rules.Route inherited = rules.route(Rules.ALL, sub, false, "NL");
        check(!inherited.tor && inherited.country == null && host.equals(inherited.site)
                && !rules.route(Rules.DOMAINS, sub, false, null).tor, "exception covers nested subdomains");
        check("DE".equals(rules.route(Rules.ALL, "not" + host, false, "NL").country)
                && "NL".equals(rules.route(Rules.ALL, host + ".net", false, "NL").country),
                "exceptions respect domain label boundaries");
        check(rules.route(Rules.ALL, sub, true, null).tor && rules.route(Rules.ALL, host, true, null).tor
                && rules.route(Rules.ALL, "", false, null).tor, "no bypass for unknown owner or missing host");
        RouteReason why = RouteReason.from(inherited, false, Rules.ALL, sub);
        check(why.reason == R.string.why_exception && host.equals(why.site), "explain inherited exception");
        Set<String> torSites = new HashSet<>(state.domains);
        torSites.add("sub." + host);
        Rules.RoutingState nested = new Rules.RoutingState(state.apps, torSites, state.countries, direct);
        Rules.Route inside = nested.route(Rules.ALL, sub, false, "NL");
        check(inside.tor && inside.country == null && ("sub." + host).equals(inside.site)
                && !nested.route(Rules.ALL, "other." + host, false, "NL").tor,
                "more specific Tor rule overrides only its branch of a direct exception");
        check(RuleBatch.REMOVE.edit(rules, direct, false, null).equals(state), "remove exception");
        SettingsBackup data = new SettingsBackup(state.apps, state.domains, null, false, state.countries, direct);
        SettingsBackup restored = SettingsBackup.parse(data.encode(false));
        check(restored.directSites.equals(direct) && !new Rules.RoutingState(restored.apps, restored.sites,
                restored.exitCountries, restored.directSites).route(Rules.ALL, sub, false, "NL").tor,
                "stored exceptions cover subdomains after restore");
        String saved = new String(data.encode(false), StandardCharsets.UTF_8);
        rejected(() -> SettingsBackup.decode(saved.replace(host, "service.onion")), "onion bypass rejected");
        rejected(() -> SettingsBackup.decode(saved.replace(host, "example.org")), "conflicting backup rejected");
        ExitLatency.Round round = new ExitLatency.Round();
        round.sample("DE", 220);
        round.sample("NL", 60);
        check(round.winner(2, 3) == null, "no partial automatic exit");
        round.sample("FR", 140);
        check("NL".equals(round.winner(3, 3)) && new ExitLatency.Round().winner(3, 3) == null,
                "fastest successful exit or regular Tor");
        String feed = "[{\"tag_name\":\"1.2.4\",\"body\":\"new\",\"assets\":[{\"name\":\"Veil-1.2.4.apk\","
                + "\"size\":7,\"browser_download_url\":\"https://example.org/file\"}]},"
                + "{\"tag_name\":\"v1.2.3\",\"body\":\"installed\"}]";
        ReleaseCheck next = ReleaseCheck.latest(feed, "1.2.3", false);
        check(next.newer && next.apkSize == 7 && next.notes.equals("new")
                && ReleaseCheck.notesFor(feed, "1.2.3", 22).equals("installed")
                && ReleaseCheck.notesFor(feed, "1.2.2", 21).isEmpty(), "tag-specific release notes");
        String oldBuild = feed.replace("new", "APK из комплекта сборки 23.");
        check(ReleaseCheck.installedNotes(oldBuild, "1.2.4", 24, false).isEmpty()
                && !ReleaseCheck.installedNotes(oldBuild, "1.2.4", 23, false).isEmpty()
                && !ReleaseCheck.latest(oldBuild, "1.2.4", false).newer, "same tag, different build notes");
        check(ReleaseCheck.latest(feed.replace("Veil-", "Other-"), "1.2.3", false).apkName == null,
                "reject unrelated APK");
        String redirect = "HTTP/1.1 302 Found\r\nLocation: https://release-assets.githubusercontent.com/a\r\n\r\n";
        check(artifact(redirect) != null, "GitHub release asset redirect");
        rejected(() -> artifact(redirect.replace(".com/", ".com.example.org/")), "unexpected redirect blocked");
        rejected(() -> artifact("HTTP/1.1 200 OK\r\nContent-Length: 2\r\n\r\n12"), "asset size mismatch");
        check(artifact("HTTP/1.1 200 OK\r\nContent-Length: 7\r\n\r\n1234567") == null, "exact APK size");
    }

    private static java.net.URI artifact(String data) throws IOException {
        return ReleaseCheck.http(new ByteArrayInputStream(data.getBytes(StandardCharsets.UTF_8)),
                new java.io.ByteArrayOutputStream(), 7, true);
    }

    public static void main(String[] args) throws Exception {
        noticeTests();
        check("example.org".equals(Rules.parseDomain(" HTTPS://EXAMPLE.org.:443/page?x=1 ")), "URL normalization");
        check("example.org".equals(Rules.parseDomain("example.org/?to=https://example.net")), "embedded URL in query");
        check("xn--e1afmkfd.xn--p1ai".equals(Rules.parseDomain("пример.рф")), "IDN normalization");
        for (String invalid : new String[]{"", "127.0.0.1", "[::1]", ".site.org", "https://a@b.org",
                "foo.org:0", "foo.org:65536", "ftp://example.org", "a..org", "a-.org", "one"}) {
            check(Rules.parseDomain(invalid) == null, "invalid domain " + invalid);
        }
        Rules.SiteBatch batch = new Rules.SiteBatch("a.org\r\n\nhttps://A.org/path\rb.org");
        check(batch.errorLine == 0 && batch.domains.size() == 2, "batch ignores empty lines and duplicates");
        Rules.SiteBatch broken = new Rules.SiteBatch("a.org\n\n?bad\nb.org");
        check(broken.errorLine == 3 && broken.domains.isEmpty(), "invalid batch is atomic");
        Set<String> domains = new HashSet<>(Arrays.asList("example.org", "docs.example.org"));
        check("docs.example.org".equals(Rules.matchingDomain(domains, "sub.docs.example.org")), "most specific rule");
        check(Rules.matchingDomain(domains, "notexample.org") == null, "domain boundary");
        Rules.ExitCountries countries = new Rules.ExitCountries(Collections.singletonMap("com.example", "NL"),
                Collections.singletonMap("example.org", "DE"));
        check("DE".equals(countries.resolve("example.org", "com.example")), "site country takes priority");
        check(countries.resolve("docs.example.org", "com.example") == null
                && "NL".equals(countries.resolve(null, "com.example")), "only unmatched sites use app country");
        Rules.RoutingState snapshot = new Rules.RoutingState(Collections.singletonMap("com.example", Rules.ALL),
                domains, countries);
        check(snapshot.appModes(Collections.singleton("com.example")).get("com.example") == Rules.ALL,
                "full-app capture still includes sites without rules");
        check(snapshot.appModes(Collections.singleton("com.browser")).get("com.browser") == Rules.DOMAINS,
                "site-only browser rule");
        check(!snapshot.equals(new Rules.RoutingState(snapshot.apps, domains,
                new Rules.ExitCountries(countries.apps, Collections.emptyMap()))), "pending country changes");
        check(Rules.ownsApp("com.a+com.b", "com.b") && !Rules.ownsApp("com.a+com.bc", "com.b"), "shared UID");
        check(Rules.isExcluded("net.torroutes.app.test") && Rules.isExcluded(Rules.TOR_BROWSER), "excluded packages");
        SettingsBackup copy = new SettingsBackup(snapshot.apps, domains,
                new Rules.BridgeSettings(BridgeProfile.AUTO, Rules.PRIMARY_BRIDGES, "", ""), false, countries);
        SettingsBackup restored = SettingsBackup.parse(SettingsBackup.readFile(new ByteArrayInputStream(copy.encode(true))));
        check(snapshot.equals(new Rules.RoutingState(restored.apps, restored.sites, restored.exitCountries)), "backup round trip");
        backupTests(copy);
        recoveryTests();
        featureTests(copy);
        interfaceTests(snapshot);
        updateTests(snapshot);
        try {
            SettingsBackup.decode("{\"format\":77}");
            throw new AssertionError("unknown format accepted");
        } catch (JSONException expected) {
            check(true, "unknown backup version rejected");
        }
        Traffic.Entry tor = new Traffic.Entry("com.app", "Reader", "a.org", true, "DE", "192.0.2.4", null);
        Traffic.Entry direct = new Traffic.Entry("com.web", "Browser", "b.org", false, null, null, null);
        check(tor.matches(1, "read") && !direct.matches(1, "") && direct.matches(2, "b.org"), "route filters");
        check(tor.matches(0, "192.0.2") && !tor.matches(2, "192"), "exit search");
        Traffic.put(tor);
        Traffic.put(new Traffic.Entry("com.app", "Reader", "a.org", true, null, null, null, RouteProblem.TIMEOUT));
        check(Traffic.latest().get(0).problem == RouteProblem.TIMEOUT, "recent exit does not hide a connection failure");
        Traffic.put(direct);
        Traffic.measure("com.app", "a.org", 24);
        Traffic.clearHistory();
        check(Traffic.latest().isEmpty() && Traffic.latestLatency("com.app") == 24, "history and latency independence");
        for (int i = 0; i < 300; i++) {
            Traffic.put(new Traffic.Entry("com.app", "Reader", i + ".org", false, null, null, null));
        }
        check(Traffic.latest().size() == 240 && Traffic.latest().get(0).host.equals("299.org"), "bounded, newest first");
        Traffic.updateVpn(true, true, "Tor подключён · напрямую");
        check(Traffic.onlineSince > 0, "online timer starts");
        Traffic.updateVpn(true, true, "Переподключаем Tor…");
        check(Traffic.onlineSince == 0 && Traffic.capturing, "Tor reconnect resets timer without losing VPN");
        System.out.println("PASS " + count);
    }
}
