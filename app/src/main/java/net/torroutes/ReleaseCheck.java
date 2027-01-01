package net.torroutes;

import android.content.Context;
import android.content.pm.PackageInfo;
import android.content.pm.PackageManager;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.Socket;
import java.net.InetSocketAddress;
import java.net.URI;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;

/** Only query Gi2mie/Veil. Keep the same transport through all GitHub redirects. */
final class ReleaseCheck {
    static final String HOST = "api.github.com";
    static final String PAGE = "https://github.com/Gi2mie/Veil/releases";
    private static final String PATH = "/repos/Gi2mie/Veil/releases?per_page=20";
    private static final int MAX_BYTES = 768 * 1024;
    // One GitHub tag can cover several builds. Prefer the bundled notes for a different build.
    private static final Pattern NOTES_BUILD = Pattern.compile("из комплекта сборки\\s+(\\d+)\\.");
    private static final Pattern TAG = Pattern.compile("(?i)^v?([0-9]{1,6})\\.([0-9]{1,6})(?:\\.([0-9]{1,6}))?(?:-test(?:[.-]?[0-9]{1,5})?)?$");

    static final class Limited extends IOException {}
    final String version;
    final boolean preview;
    final boolean newer;

    final String notes;
    final String apkName;
    final int apkSize;
    final String digest;

    private ReleaseCheck(JSONObject entry, String version, boolean preview, boolean newer) {
        this.version = version;
        this.preview = preview;
        this.newer = newer;
        notes = entry.isNull("body") ? "" : entry.optString("body").trim();
        JSONArray assets = entry.optJSONArray("assets");
        String expected = "Veil-" + version.replaceFirst("^[vV]", "");
        JSONObject selected = null;
        for (int i = 0; assets != null && i < assets.length(); i++) {
            JSONObject asset = assets.optJSONObject(i);
            if (asset == null) continue;
            String name = asset.optString("name");
            long size = asset.optLong("size");
            if (size <= 0 || size > 160 * 1024 * 1024) continue;
            if (name.equals(expected + ".apk")) { selected = asset; break; }
            if (preview && name.equals(expected + "-Test.apk")) selected = asset;
        }
        apkName = selected == null ? null : selected.optString("name");
        apkSize = selected == null ? 0 : selected.optInt("size");
        digest = selected == null || selected.isNull("digest") ? "" : selected.optString("digest");
    }

    static String notesFor(String json, String version, long build) throws JSONException {
        JSONArray releases = new JSONArray(json);
        for (int i = 0; i < releases.length(); i++) {
            JSONObject entry = releases.optJSONObject(i);
            if (entry == null || entry.optBoolean("draft") || entry.isNull("body")) continue;
            String tag = entry.optString("tag_name");
            if (tag.equals(version) || tag.equals("v" + version)) {
                String body = entry.optString("body").trim();
                Matcher marker = NOTES_BUILD.matcher(body);
                return marker.find() && !Long.toString(build).equals(marker.group(1)) ? "" : body;
            }
        }
        return "";
    }

    static String installedNotes(String json, String version, long build, boolean viaTor) throws JSONException {
        String notes = notesFor(json, version, build);
        if (!notes.isEmpty() || new JSONArray(json).length() < 20 || number(version) < 0) return notes;
        // Older installations can be outside the first page of releases.
        for (String tag : new String[]{version, "v" + version}) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try {
                get(URI.create("https://" + HOST + "/repos/Gi2mie/Veil/releases/tags/" + tag),
                        viaTor, out, MAX_BYTES, false);
                return notesFor("[" + out.toString("UTF-8") + "]", version, build);
            } catch (Limited limited) {
                break;
            } catch (IOException | JSONException ignored) {}
        }
        return "";
    }

    static PackageInfo installed(Context context) {
        try {
            return context.getPackageManager().getPackageInfo(context.getPackageName(), 0);
        } catch (PackageManager.NameNotFoundException impossible) { throw new IllegalStateException(impossible); }
    }

    static String version(Context context) {
        PackageInfo app = installed(context);
        return context.getString(R.string.about_version, app.versionName, app.getLongVersionCode());
    }

    static long number(String name) {
        Matcher m = TAG.matcher(name);
        if (!m.matches()) return -1;
        return Long.parseLong(m.group(1)) * 1_000_000_000_000L + Long.parseLong(m.group(2)) * 1_000_000L
                + (m.group(3) == null ? 0 : Integer.parseInt(m.group(3)));
    }

    static ReleaseCheck latest(String json, String installed, boolean allowTests) throws JSONException {
        JSONArray releases = new JSONArray(json);
        long current = number(installed);
        if (current < 0) throw new JSONException("Unknown installed version");
        long highest = -1;
        ReleaseCheck best = null;
        for (int i = 0; i < releases.length(); i++) {
            JSONObject entry = releases.optJSONObject(i);
            if (entry == null || entry.optBoolean("draft")) continue;
            String tag = entry.optString("tag_name", "");
            boolean test = entry.optBoolean("prerelease") || tag.contains("-");
            if (!allowTests && test) continue;
            long value = number(tag);
            if (value < 0 || value < highest || value == highest && (test || best != null && !best.preview)) continue;
            highest = value;
            best = new ReleaseCheck(entry, tag, test, value > current);
        }
        return best;
    }

    static String releases(boolean viaTor) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        get(URI.create("https://" + HOST + PATH), viaTor, out, MAX_BYTES, false);
        return out.toString("UTF-8");
    }

    void download(boolean viaTor, OutputStream out) throws IOException {
        if (!newer || apkName == null) throw new IOException("No APK");
        URI uri = URI.create(PAGE + "/download/" + version + "/" + apkName);
        for (int hop = 0; hop < 4; hop++) {
            URI next = get(uri, viaTor, out, apkSize, true);
            if (next == null) return;
            uri = next;
        }
        throw new IOException("Too many redirects");
    }

    private static URI get(URI uri, boolean viaTor, OutputStream out, int limit, boolean apk) throws IOException {
        String host = uri.getHost();
        TorCheck.Request<URI> request = socket -> {
            if (viaTor != Traffic.running) throw new IOException("VPN changed");
            try (SSLSocket tls = (SSLSocket) HttpsURLConnection.getDefaultSSLSocketFactory()
                    .createSocket(socket, host, 443, true)) {
                tls.setSoTimeout(apk ? 45_000 : 15_000);
                SSLParameters settings = tls.getSSLParameters();
                settings.setEndpointIdentificationAlgorithm("HTTPS");
                tls.setSSLParameters(settings);
                tls.startHandshake();
                String path = uri.getRawPath() + (uri.getRawQuery() == null ? "" : "?" + uri.getRawQuery());
                tls.getOutputStream().write(("GET " + path + " HTTP/1.1\r\nHost: " + host +
                        "\r\nUser-Agent: Veil-Android\r\nAccept: " + (apk ? "application/octet-stream" : "application/vnd.github+json") +
                        "\r\nAccept-Encoding: identity\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                return http(new BufferedInputStream(tls.getInputStream()), out, limit, apk);
            }
        };
        if (viaTor) return RouteVpn.githubViaTor(host, request);
        if (Traffic.running) throw new IOException("VPN changed");
        try (Socket socket = new Socket(java.net.Proxy.NO_PROXY)) {
            socket.connect(new InetSocketAddress(host, 443), 12_000);
            return request.run(socket);
        }
    }

    static String http(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        http(in, out, MAX_BYTES, false);
        return out.toString("UTF-8");
    }

    static URI http(InputStream in, OutputStream out, int limit, boolean apk) throws IOException {
        String status = TorEngine.readLine(in, 256);
        if (!status.matches("HTTP/1\\.[01] [0-9]{3}(?: .*)?")) throw new IOException("Invalid response");
        int code = Integer.parseInt(status.substring(9, 12));
        if (code == 403 || code == 429) throw new Limited();
        boolean redirect = apk && (code == 301 || code == 302 || code == 303 || code == 307 || code == 308);
        if (code != 200 && !redirect) throw new IOException("Release request failed");
        boolean chunked = false;
        int length = -1;
        String location = "";
        for (int i = 0; i < 80; i++) {
            String line = TorEngine.readLine(in, 8192);
            if (line.isEmpty()) {
                if (redirect) {
                    URI next;
                    try { next = URI.create(location); }
                    catch (IllegalArgumentException e) { throw new IOException("Invalid redirect"); }
                    if (!"https".equals(next.getScheme()) || next.getRawUserInfo() != null || next.getPort() != -1
                            || !("release-assets.githubusercontent.com".equals(next.getHost())
                            || "objects.githubusercontent.com".equals(next.getHost())))
                        throw new IOException("Unexpected asset host");
                    return next;
                }
                if (chunked && length >= 0) throw new IOException("Ambiguous length");
                copy(in, out, length, chunked, limit, apk);
                return null;
            }
            int colon = line.indexOf(':');
            if (colon < 1) throw new IOException("Invalid header");
            String key = line.substring(0, colon);
            String value = line.substring(colon + 1).trim();
            if (key.equalsIgnoreCase("Location")) location = value;
            if (!redirect && key.equalsIgnoreCase("Content-Length")) {
                if (length != -1) throw new IOException("Duplicate length");
                length = size(value, 10, limit);
            }
            if (key.equalsIgnoreCase("Transfer-Encoding")) {
                if (!value.equalsIgnoreCase("chunked")) throw new IOException("Unknown transfer encoding");
                chunked = true;
            }
        }
        throw new IOException("Too many headers");
    }

    private static int size(String value, int radix, int limit) throws IOException {
        try {
            int length = Integer.parseInt(value, radix);
            if (length >= 0 && length <= limit) return length;
        } catch (NumberFormatException ignored) {}
        throw new IOException("Invalid length");
    }

    private static void copy(InputStream in, OutputStream out, int length, boolean chunked,
                             int limit, boolean exact) throws IOException {
        byte[] buffer = new byte[32768];
        int total = 0;
        for (int part = 0; ; part++) {
            if (part >= 65536) throw new IOException("Too many chunks");
            int left = chunked ? size(TorEngine.readLine(in, 128).split(";", 2)[0], 16, limit - total) : length;
            if (left == 0) break;
            while (left != 0) {
                int n = in.read(buffer, 0, left < 0 ? buffer.length : Math.min(left, buffer.length));
                if (n < 0 && left < 0) break;
                if (n <= 0 || total + n > limit) throw new IOException("Invalid response length");
                out.write(buffer, 0, n);
                total += n;
                if (left > 0) left -= n;
            }
            if (!chunked) break;
            if (!TorEngine.readLine(in, 2).isEmpty()) throw new IOException("Invalid chunk");
        }
        if (exact && total != limit) throw new IOException("Incomplete APK");
    }
}
