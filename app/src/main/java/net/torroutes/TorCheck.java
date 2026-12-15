package net.torroutes;

import android.net.InetAddresses;
import android.net.LocalSocket;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.Executor;

import javax.net.ssl.HttpsURLConnection;
import javax.net.ssl.SSLParameters;
import javax.net.ssl.SSLSocket;

import org.json.JSONException;
import org.json.JSONObject;

final class TorCheck {
    static final String HOST = "check.torproject.org";

    private TorCheck() {}

    static void requireTorExit(LocalSocket upstream, Executor workers) throws IOException {
        withSocket(upstream, workers, socket -> { requireTorExit(socket); return null; });
    }

    interface Request<T> { T run(Socket socket) throws IOException; }

    static <T> T withSocket(LocalSocket upstream, Executor workers, Request<T> request) throws IOException {
        InetAddress loopback = InetAddresses.parseNumericAddress("127.0.0.1");
        // A connected TCP socket lets Android TLS verify the host over the Unix Tor socket.
        try (ServerSocket listener = new ServerSocket(0, 1, loopback);
             Socket client = new Socket(Proxy.NO_PROXY)) {
            listener.setSoTimeout(1_500);
            client.connect(new InetSocketAddress(loopback, listener.getLocalPort()), 1_500);
            try (Socket peer = listener.accept()) {
                if (peer.getPort() != client.getLocalPort()) throw new IOException("Unexpected local peer");
                listener.close();
                workers.execute(() -> {
                    try {
                        TorEngine.transfer(peer.getInputStream(), upstream.getOutputStream());
                        upstream.shutdownOutput();
                    } catch (IOException e) {
                        TorEngine.closeQuietly(upstream);
                    }
                });
                workers.execute(() -> {
                    try {
                        TorEngine.transfer(upstream.getInputStream(), peer.getOutputStream());
                        peer.shutdownOutput();
                    } catch (IOException e) {
                        TorEngine.closeQuietly(peer);
                    }
                });
                return request.run(client);
            }
        }
    }

    static void requireTorExit(Socket remote) throws IOException {
        try (SSLSocket tls = (SSLSocket) HttpsURLConnection.getDefaultSSLSocketFactory()
                .createSocket(remote, HOST, 443, true)) {
            tls.setSoTimeout(8_000);
            SSLParameters parameters = tls.getSSLParameters();
            parameters.setEndpointIdentificationAlgorithm("HTTPS");
            tls.setSSLParameters(parameters);
            tls.startHandshake();
            tls.getOutputStream().write(("GET /api/ip HTTP/1.0\r\nHost: " + HOST +
                    "\r\nAccept: application/json\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
            DataInputStream input = new DataInputStream(tls.getInputStream());
            if (!TorEngine.readLine(input, 128).matches("HTTP/1\\.[01] 200(?: .*)?")) {
                throw new IOException("Tor Project check returned an unexpected response");
            }
            int length = -1;
            for (int count = 0; count < 32; count++) {
                String header = TorEngine.readLine(input, 2048);
                if (header.isEmpty()) break;
                if (header.regionMatches(true, 0, "Content-Length:", 0, 15)) {
                    try {
                        length = Integer.parseInt(header.substring(15).trim());
                    } catch (NumberFormatException e) {
                        throw new IOException("Invalid Tor Project check length", e);
                    }
                }
                if (count == 31) throw new IOException("Too many Tor Project check headers");
            }
            if (length < 1 || length > 4096) throw new IOException("Invalid Tor Project check length");
            byte[] body = new byte[length];
            input.readFully(body);
            try {
                if (!Boolean.TRUE.equals(new JSONObject(new String(body, StandardCharsets.UTF_8)).opt("IsTor"))) {
                    throw new IOException("Tor Project did not confirm a Tor exit");
                }
            } catch (JSONException e) {
                throw new IOException("Invalid Tor Project check body", e);
            }
        }
    }
}

