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
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;

/** Manual check only. Always show the project's fixed URL, never a URL supplied by the response. */
final class ReleaseCheck {
    static final String HOST = "api.github.com";
    static final String PAGE = "https://github.com/Gi2mie/Veil/releases";
    private static final String PATH = "/repos/Gi2mie/Veil/releases?per_page=20";
    private static final int MAX_BYTES = 768 * 1024;
    private static final Pattern TAG = Pattern.compile("(?i)^v?([0-9]{1,6})\\.([0-9]{1,6})(?:\\.([0-9]{1,6}))?(?:-test(?:[.-]?[0-9]{1,5})?)?$");

    static final class Limited extends IOException {}
    final String version;
    final boolean preview;
    final boolean newer;

    private ReleaseCheck(String version, boolean preview, boolean newer) {
        this.version = version;
        this.preview = preview;
        this.newer = newer;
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
            best = new ReleaseCheck(tag, test, value > current);
        }
        return best;
    }

    static String direct() throws IOException {
        if (Traffic.running) throw new IOException("Connection changed");
        HttpsURLConnection url = (HttpsURLConnection)new URL("https://" + HOST + PATH).openConnection();
        url.setInstanceFollowRedirects(false);
        url.setConnectTimeout(10_000);
        url.setReadTimeout(12_000);
        url.setUseCaches(false);
        url.setRequestProperty("User-Agent", "Veil-Android");
        url.setRequestProperty("Accept", "application/vnd.github+json");
        try {
            checkStatus(url.getResponseCode());
            try (InputStream source = url.getInputStream()) { return read(source, -1, false); }
        } finally { url.disconnect(); }
    }

    static String fetch(Socket socket) throws IOException {
        try (SSLSocket tls = (SSLSocket) HttpsURLConnection.getDefaultSSLSocketFactory()
                .createSocket(socket, HOST, 443, true)) {
            tls.setSoTimeout(15_000);
            SSLParameters settings = tls.getSSLParameters();
            settings.setEndpointIdentificationAlgorithm("HTTPS");
            tls.setSSLParameters(settings);
            tls.startHandshake();
            tls.getOutputStream().write(("GET " + PATH + " HTTP/1.1\r\nHost: " + HOST +
                    "\r\nUser-Agent: Veil-Android\r\nAccept: application/vnd.github+json\r\n" +
                    "Accept-Encoding: identity\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            return http(new BufferedInputStream(tls.getInputStream()));
        }
    }

    private static void checkStatus(int code) throws IOException {
        if (code == 403 || code == 429) throw new Limited();
        if (code != 200) throw new IOException("Release request failed");
    }

    static String http(InputStream in) throws IOException {
        String status = TorEngine.readLine(in, 256);
        if (!status.matches("HTTP/1\\.[01] [0-9]{3}(?: .*)?")) throw new IOException("Invalid response");
        checkStatus(Integer.parseInt(status.substring(9, 12)));
        boolean chunked = false;
        int length = -1;
        for (int i = 0; i < 80; i++) {
            String line = TorEngine.readLine(in, 8192);
            if (line.isEmpty()) return read(in, length, chunked);
            int colon = line.indexOf(':');
            if (colon < 1) throw new IOException("Invalid header");
            String key = line.substring(0, colon);
            String value = line.substring(colon + 1).trim();
            if (key.equalsIgnoreCase("Content-Length")) length = size(value, 10);
            if (key.equalsIgnoreCase("Transfer-Encoding")) {
                if (!value.equalsIgnoreCase("chunked")) throw new IOException("Unknown transfer encoding");
                chunked = true;
            }
        }
        throw new IOException("Too many headers");
    }

    private static int size(String value, int radix) throws IOException {
        try {
            int length = Integer.parseInt(value, radix);
            if (length >= 0 && length <= MAX_BYTES) return length;
        } catch (NumberFormatException ignored) {}
        throw new IOException("Invalid length");
    }

    private static String read(InputStream in, int length, boolean chunked) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int part = 0; ; part++) {
            if (part >= 4096) throw new IOException("Too many chunks");
            int left = chunked ? size(TorEngine.readLine(in, 128).split(";", 2)[0], 16) : length;
            if (left == 0) break;
            while (left != 0) {
                int n = in.read(buffer, 0, left < 0 ? buffer.length : Math.min(left, buffer.length));
                if (n < 0 && left < 0) break;
                if (n <= 0 || out.size() + n > MAX_BYTES) throw new IOException("Invalid response length");
                out.write(buffer, 0, n);
                if (left > 0) left -= n;
            }
            if (!chunked) break;
            if (!TorEngine.readLine(in, 2).isEmpty()) throw new IOException("Invalid chunk");
        }
        return out.toString("UTF-8");
    }
}
