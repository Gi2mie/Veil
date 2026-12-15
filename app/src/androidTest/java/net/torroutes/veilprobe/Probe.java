package net.torroutes.veilprobe;

import android.app.Activity;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.os.Bundle;
import android.os.ResultReceiver;
import android.widget.TextView;
import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.DatagramPacket;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;
import org.json.JSONObject;

/** Runs under its own UID. Only the Tor Project endpoint is used and no exit IP is recorded. */
public final class Probe extends Activity {
    private static final String HOST = "check.torproject.org";
    private static final int BLOCKED = 1, TOR = 2, OTHER = 3;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        ResultReceiver reply = getIntent().getParcelableExtra("result");
        if (reply == null) { finish(); return; }
        TextView view = new TextView(this);
        view.setText("Veil · DNS / IPv4 / IPv6");
        view.setGravity(17);
        setContentView(view);
        boolean outage = getIntent().getBooleanExtra("outage", false);
        new Thread(() -> {
            Bundle report = new Bundle();
            try {
                ConnectivityManager cm = getSystemService(ConnectivityManager.class);
                Network net = cm.getActiveNetwork();
                if (!vpn(cm, net)) throw new IOException("VPN missing");
                InetAddress v4 = dns(net, false);
                InetAddress v6 = dns(net, true);
                report.putBoolean("dns", true);
                int timeout = outage ? 1000 : 15000;
                CompletableFuture<Integer> first = CompletableFuture.supplyAsync(() -> tls(net, v4, timeout));
                CompletableFuture<Integer> second = CompletableFuture.supplyAsync(() -> tls(net, v6, timeout));
                int a = first.get(25, TimeUnit.SECONDS);
                int b = second.get(25, TimeUnit.SECONDS);
                report.putInt("v4", a);
                report.putInt("v6", b);
                report.putBoolean("vpn", vpn(cm, net));
                int expected = outage ? BLOCKED : TOR;
                report.putBoolean("ok", report.getBoolean("vpn") && a == expected && b == expected);
            } catch (Exception failure) {
                report.putString("error", failure.getClass().getSimpleName());
            } finally {
                reply.send(1, report);
                runOnUiThread(this::finish);
            }
        }, "probe").start();
    }

    private boolean vpn(ConnectivityManager cm, Network net) {
        NetworkCapabilities caps = cm.getNetworkCapabilities(net);
        return net != null && net.equals(cm.getActiveNetwork()) && caps != null
                && caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN);
    }

    private InetAddress dns(Network net, boolean ipv6) throws IOException {
        ByteArrayOutputStream packet = new ByteArrayOutputStream();
        DataOutputStream query = new DataOutputStream(packet);
        query.writeShort(0x19A5);
        query.writeShort(0x0100);
        query.writeShort(1);
        query.write(new byte[6]);
        for (String label : HOST.split("\\.")) {
            query.writeByte(label.length());
            query.writeBytes(label);
        }
        query.writeByte(0);
        query.writeShort(ipv6 ? 28 : 1);
        query.writeShort(1);
        byte[] request = packet.toByteArray();
        byte[] bytes = new byte[512];
        DatagramPacket response = new DatagramPacket(bytes, bytes.length);
        try (DatagramSocket socket = new DatagramSocket()) {
            net.bindSocket(socket);
            socket.setSoTimeout(1200);
            socket.connect(InetAddress.getByName(ipv6 ? "fd74:6f72:1::1" : "10.231.90.1"), 53);
            socket.send(new DatagramPacket(request, request.length));
            socket.receive(response);
        }
        int n = response.getLength();
        int size = ipv6 ? 16 : 4;
        if (n < request.length + 12 + size || bytes[0] != request[0] || bytes[1] != request[1]
                || (bytes[2] & 128) == 0 || bytes[7] != 1 || bytes[n - size - 1] != size) {
            throw new IOException("DNS response");
        }
        byte[] raw = Arrays.copyOfRange(bytes, n - size, n);
        boolean mapped = ipv6 ? raw[0] == (byte) 0xfd && raw[1] == 0x74 && raw[2] == 0x6f
                && raw[3] == 0x72 && raw[4] == 0x72 && raw[5] == 0x6f
                : raw[0] == (byte) 198 && (raw[1] == 18 || raw[1] == 19);
        if (!mapped) throw new IOException("Expected a local Veil address");
        return InetAddress.getByAddress(raw);
    }

    private int tls(Network net, InetAddress ip, int timeout) {
        boolean handshake = false;
        try (Socket socket = net.getSocketFactory().createSocket()) {
            socket.connect(new InetSocketAddress(ip, 443), timeout);
            try (SSLSocket tls = (SSLSocket) HttpsURLConnection.getDefaultSSLSocketFactory()
                    .createSocket(socket, HOST, 443, true)) {
                SSLParameters options = tls.getSSLParameters();
                options.setEndpointIdentificationAlgorithm("HTTPS");
                tls.setSSLParameters(options);
                tls.setSoTimeout(timeout);
                tls.startHandshake();
                handshake = true;
                tls.getOutputStream().write(("GET /api/ip HTTP/1.0\r\nHost: " + HOST
                        + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                InputStream input = tls.getInputStream();
                byte[] bytes = new byte[8192];
                int used = 0;
                for (int n; used < bytes.length && (n = input.read(bytes, used, bytes.length - used)) > 0;) used += n;
                String response = new String(bytes, 0, used, StandardCharsets.UTF_8);
                int split = response.indexOf("\r\n\r\n");
                return split > 0 && response.startsWith("HTTP/1.") && response.substring(9, 12).equals("200")
                        && new JSONObject(response.substring(split + 4)).getBoolean("IsTor") ? TOR : OTHER;
            }
        } catch (IOException e) {
            return handshake ? OTHER : BLOCKED;
        } catch (Exception e) { return OTHER; }
    }
}
