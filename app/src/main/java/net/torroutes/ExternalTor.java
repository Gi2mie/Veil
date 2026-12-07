package net.torroutes;

import android.net.InetAddresses;

import java.io.Closeable;
import java.io.DataInputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.Proxy;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.Set;

final class ExternalTor implements Closeable {
    static final String ORBOT_PACKAGE = "org.torproject.android";
    static final String READY_STATUS = "Tor подключён · Orbot";
    private static final InetSocketAddress PROXY = new InetSocketAddress(
            InetAddresses.parseNumericAddress("127.0.0.1"), 9050);
    private final Set<Socket> sockets = new HashSet<>();
    private boolean closed;
    volatile boolean verified;

    static final class ProxyUnavailable extends IOException {
        ProxyUnavailable(IOException cause) {
            super("Orbot SOCKS5 unavailable", cause);
        }
    }

    Socket open(String isolation, String ip, String host, int port, int timeout) throws IOException {
        Socket socket = new Socket(Proxy.NO_PROXY);
        synchronized (this) {
            if (closed) {
                socket.close();
                throw new IOException("External Tor session closed");
            }
            sockets.add(socket);
        }
        try {
            DataInputStream reply;
            OutputStream output;
            String step = "Подключение к локальному SOCKS5";
            try {
                // This socket stays on loopback. Only Orbot opens the upstream connection.
                socket.connect(PROXY, 1_500);
                step = "Согласование SOCKS5";
                socket.setSoTimeout(2_000);
                reply = new DataInputStream(socket.getInputStream());
                output = socket.getOutputStream();
                // Orbot's Tor listener can use the credentials to isolate streams.
                output.write(new byte[]{5, 1, 2});
                if (reply.readUnsignedShort() != 0x0502) throw new IOException("SOCKS5 authentication unavailable");
                byte[] username = isolation.getBytes(StandardCharsets.US_ASCII);
                output.write(1);
                output.write(username.length);
                output.write(username);
                output.write(new byte[]{1, 'x'});
                if (reply.readUnsignedShort() != 0x0100) throw new IOException("SOCKS5 authentication failed");
            } catch (IOException e) {
                Diagnostics.failure("Orbot", step, e);
                throw new ProxyUnavailable(e);
            }

            socket.setSoTimeout(timeout);
            output.write(new byte[]{5, 1, 0});
            if (host.isEmpty()) {
                byte[] address = InetAddresses.parseNumericAddress(ip).getAddress();
                output.write(address.length == 4 ? 1 : 4);
                output.write(address);
            } else {
                byte[] domain = host.getBytes(StandardCharsets.US_ASCII);
                output.write(3);
                output.write(domain.length);
                output.write(domain);
            }
            output.write(new byte[]{(byte) (port >> 8), (byte) port});
            int version = reply.readUnsignedByte();
            int result = reply.readUnsignedByte();
            int reserved = reply.readUnsignedByte();
            if (version != 5 || reserved != 0) throw new IOException("Invalid SOCKS5 result");
            if (result != 0) throw new IOException("SOCKS5 CONNECT failed (" + result + ")");
            int addressLength;
            switch (reply.readUnsignedByte()) {
                case 1: addressLength = 4; break;
                case 3: addressLength = reply.readUnsignedByte(); break;
                case 4: addressLength = 16; break;
                default: throw new IOException("Invalid SOCKS5 address");
            }
            reply.readFully(new byte[addressLength + 2]);
            socket.setSoTimeout(0);
            return socket;
        } catch (IOException | RuntimeException e) {
            release(socket);
            throw e;
        }
    }

    void verify(String isolation) throws IOException {
        Socket remote = open(isolation, "", TorCheck.HOST, 443, 10_000);
        try {
            TorCheck.requireTorExit(remote);
        } finally {
            release(remote);
        }
    }

    synchronized void release(Socket socket) {
        sockets.remove(socket);
        TorEngine.closeQuietly(socket);
    }

    synchronized boolean invalidate() {
        boolean wasVerified = verified;
        verified = false;
        return wasVerified;
    }

    @Override public synchronized void close() {
        closed = true;
        verified = false;
        sockets.forEach(TorEngine::closeQuietly);
        sockets.clear();
    }
}

