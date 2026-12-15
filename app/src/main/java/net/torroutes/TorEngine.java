package net.torroutes;

import android.content.Context;
import android.net.InetAddresses;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.EOFException;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class TorEngine implements Closeable {
    private static final Pattern USER = Pattern.compile("(?:^| )SOCKS_USERNAME=\"?([a-z0-9]{1,48})\"?(?: |$)");
    private static final Pattern BOOTSTRAP = Pattern.compile("Bootstrapped (\\d+)%");
    private static final Pattern PROGRESS = Pattern.compile("PROGRESS=(\\d+)");
    private static final Pattern FINGERPRINT = Pattern.compile("[a-fA-F0-9]{40}");

    interface Status {
        void show(String status, boolean ready);
    }

    interface RouteReport {
        void show(String country, String exitIp, String message);
    }

    interface SocketRegistration {
        void opened(LocalSocket socket) throws IOException;

        default void check() throws IOException {}
    }

    static final class SocksFailure extends IOException {
        private static final long serialVersionUID = 1L;
        final int code;

        SocksFailure(int code) {
            super("SOCKS connection failed (" + code + ")");
            this.code = code;
        }

        boolean retryable() {
            return code == 1 || code == 3 || code == 4 || code == 6;
        }
    }

    static final class ExitCountryFailure extends IOException {
        private static final long serialVersionUID = 1L;

        ExitCountryFailure() {
            super("The Tor exit country could not be verified");
        }
    }

    static final class Target {
        final String host;
        private final RouteReport report;
        private final CountDownLatch observed = new CountDownLatch(1);
        private boolean accepted;
        private String country;
        private String ip;
        private String message;
        private long latency;
        private long measuredAt;

        Target(String host, RouteReport report, boolean accepted) {
            this.host = host;
            this.report = report;
            this.accepted = accepted;
        }

        synchronized void publish(String country, String ip, String message) {
            this.country = country;
            this.ip = ip;
            this.message = message;
            if (accepted) report.show(country, ip, message);
            observed.countDown();
            recordLatency();
        }

        synchronized void accept() {
            if (accepted) return;
            accepted = true;
            if (observed.getCount() == 0) report.show(country, ip, message);
            recordLatency();
        }

        synchronized void connected(long started) {
            measuredAt = SystemClock.elapsedRealtime();
            latency = Math.max(1, measuredAt - started);
            recordLatency();
        }

        private void recordLatency() {
            if (accepted && latency > 0 && country != null) ExitLatency.record(country, latency, measuredAt);
        }

        String awaitCountry() throws InterruptedException {
            observed.await(2000, TimeUnit.MILLISECONDS);
            synchronized (this) {
                return country;
            }
        }

        void requireCountry(String expected, SocketRegistration registration) throws IOException {
            long deadline = SystemClock.elapsedRealtime() + 5_000;
            try {
                while (!observed.await(200, TimeUnit.MILLISECONDS)) {
                    registration.check();
                    if (SystemClock.elapsedRealtime() >= deadline) throw new ExitCountryFailure();
                }
                synchronized (this) {
                    if (!expected.equals(country)) throw new ExitCountryFailure();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Exit verification interrupted", e);
            }
        }
    }

    private static final class Exit {
        final String country;
        final String ip;
        final long time = SystemClock.elapsedRealtime();

        Exit(String country, String ip) {
            this.country = country;
            this.ip = ip;
        }
    }

    private final Context context;
    private final Status status;
    private final Runnable stopped;
    private final BridgeProfile profile;
    private final String exitCountry;
    private final String directorySuffix;
    private final File runtime;
    private final File probeRoot;
    private final File socksFile;
    private final File controlFile;
    private final File cookieFile;
    private final ThreadPoolExecutor exitLookups = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
            new ArrayBlockingQueue<>(192), task -> new Thread(task, "tor-exit-lookup"));
    private final Map<String, Target> targets = Collections.synchronizedMap(
            new LinkedHashMap<String, Target>(512, 0.75f, true) {
                private static final long serialVersionUID = 1L;

                @Override protected boolean removeEldestEntry(Map.Entry<String, Target> entry) {
                    return size() > 8192;
                }
            });
    private final Map<String, Exit> exits = new LinkedHashMap<String, Exit>(128, 0.75f, true) {
        private static final long serialVersionUID = 1L;

        protected boolean removeEldestEntry(Map.Entry<String, Exit> entry) {
            return size() > 128;
        }
    };
    private volatile Process daemon;
    private volatile Control watcher;
    private volatile Control queries;
    private volatile boolean closed;
    private volatile boolean eventsReady;
    private volatile boolean circuitReady;
    private volatile int progress;

    TorEngine(Context context, BridgeProfile profile, Status status, Runnable stopped) {
        this(context, profile, status, stopped, null);
    }

    TorEngine(Context context, BridgeProfile profile, Status status, Runnable stopped, String country) {
        this(context, profile, status, stopped, country, null);
    }

    TorEngine(Context context, BridgeProfile profile, Status status, Runnable stopped, String country, File probeRoot) {
        if (country != null && !country.matches("[A-Z]{2}")) throw new IllegalArgumentException("Invalid exit country");
        this.context = context;
        this.profile = profile;
        this.status = status;
        this.stopped = stopped;
        exitCountry = country;
        directorySuffix = profile.directorySuffix + (country == null ? "" : "-" + country.toLowerCase(Locale.ROOT));
        this.probeRoot = probeRoot;
        runtime = probeRoot == null ? new File(context.getFilesDir(), "tor-run" + directorySuffix)
                : new File(probeRoot, "r");
        socksFile = new File(runtime, "s");
        controlFile = new File(runtime, "c");
        cookieFile = new File(runtime, "cookie");
    }

    void start() throws IOException {
        File data = probeRoot == null ? new File(context.getNoBackupFilesDir(), "tor-data" + directorySuffix)
                : new File(probeRoot, "d");
        if ((!runtime.isDirectory() && !runtime.mkdirs()) || (!data.isDirectory() && !data.mkdirs())) {
            throw new IOException("Tor directories unavailable");
        }
        for (File file : new File[]{socksFile, controlFile, cookieFile}) file.delete();
        File geo4 = copyAsset("geoip", "geoip-04916");
        File geo6 = copyAsset("geoip6", "geoip6-04916");

        File config = new File(runtime, "torrc");
        StringBuilder configuration = new StringBuilder(
                "DataDirectory \"" + data.getAbsolutePath() + "\"\n" +
                "GeoIPFile \"" + geo4.getAbsolutePath() + "\"\n" +
                "GeoIPv6File \"" + geo6.getAbsolutePath() + "\"\n" +
                "SocksPort unix:" + socksFile.getAbsolutePath() + " IsolateSOCKSAuth\n" +
                "ControlSocket " + controlFile.getAbsolutePath() + "\n" +
                "CookieAuthentication 1\n" +
                "CookieAuthFile " + cookieFile.getAbsolutePath() + "\n" +
                "ClientOnly 1\n" +
                "SafeLogging 1\n" +
                "Log notice stdout\n");
        if (exitCountry != null) {
            configuration.append("ExitNodes {").append(exitCountry.toLowerCase(Locale.ROOT)).append("}\n");
            configuration.append("AvoidDiskWrites 1\n");
        }
        File transport = new File(context.getApplicationInfo().nativeLibraryDir, "liblyrebird.so");
        profile.appendTorrc(configuration, transport.getAbsolutePath());
        try (FileOutputStream stream = new FileOutputStream(config)) {
            stream.write(configuration.toString().getBytes(StandardCharsets.UTF_8));
        }
        synchronized (this) {
            if (closed) throw new IOException("Tor stopped");
            daemon = new ProcessBuilder(new File(context.getApplicationInfo().nativeLibraryDir, "libtor.so").getPath(),
                    "--defaults-torrc", "/dev/null", "-f", config.getAbsolutePath())
                    .redirectErrorStream(true).start();
            Diagnostics.event("Tor", "Запущен встроенный клиент · " + profile.label
                    + (exitCountry == null ? "" : " · выход " + exitCountry));
        }
        new Thread(this::readBootstrap, "tor-bootstrap").start();
        // A transport can inherit the output pipe. Process exit must not depend on EOF.
        new Thread(this::observeExit, "tor-exit").start();
        new Thread(this::watch, "tor-control").start();
    }

    private File copyAsset(String asset, String filename) throws IOException {
        File dest = new File(context.getNoBackupFilesDir(), filename);
        if (dest.isFile()) return dest;
        File tmp = File.createTempFile(filename, ".tmp", dest.getParentFile());
        try {
            try (InputStream input = context.getAssets().open(asset); FileOutputStream out = new FileOutputStream(tmp)) {
                transfer(input, out);
            }
            if (!tmp.renameTo(dest)) throw new IOException("GeoIP asset unavailable");
            return dest;
        } finally {
            tmp.delete();
        }
    }

    private void readBootstrap() {
        Process process = daemon;
        int warnedAt = -1;
        try (BufferedReader lines = new BufferedReader(new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
            for (String line; !closed && (line = lines.readLine()) != null;) {
                Matcher match = BOOTSTRAP.matcher(line);
                if (match.find()) {
                    progress = Math.max(progress, Integer.parseInt(match.group(1)));
                    updateStatus();
                }
                if (line.contains("Problem bootstrapping") && warnedAt != progress) {
                    warnedAt = progress;
                    Diagnostics.event("Tor", "Ошибка построения цепочки при подключении · " + warnedAt + "%");
                }
            }
        } catch (IOException e) {
            if (!closed) Diagnostics.failure("Tor", "Чтение статуса процесса", e);
        }
    }

    private void observeExit() {
        Process process = daemon;
        try {
            process.waitFor();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        if (!closed) {
            Diagnostics.event("Tor", "Процесс завершился · код " + process.exitValue());
            status.show("Tor остановился · " + profile.label, false);
            stopped.run();
        }
    }

    boolean running() {
        Process process = daemon;
        return !closed && process != null && process.isAlive();
    }

    boolean networkReady() {
        return running() && eventsReady && progress >= 100 && circuitReady;
    }

    private void updateStatus() {
        if (closed) return;
        if (circuitReady && eventsReady && progress >= 100) status.show("Tor подключён · " + profile.label, true);
        else if (!eventsReady && progress >= 100) status.show("Подключаем управление Tor…", false);
        else if (progress >= 100) status.show("Tor восстанавливает цепочку · " + profile.label, false);
        else status.show("Tor · " + profile.label + " · " + progress + "%", false);
    }

    private boolean readClientStatus(String line) {
        if (!line.startsWith("650 STATUS_CLIENT ")) return false;
        String[] fields = line.split(" ", 5);
        if (fields.length < 4) return true;
        switch (fields[3]) {
            case "CIRCUIT_ESTABLISHED":
                circuitReady = true;
                break;
            case "CIRCUIT_NOT_ESTABLISHED":
                circuitReady = false;
                break;
            case "BOOTSTRAP":
                Matcher match = PROGRESS.matcher(line);
                if (match.find()) progress = Math.max(progress, Integer.parseInt(match.group(1)));
                break;
            default:
                return true;
        }
        updateStatus();
        return true;
    }

    private void watch() {
        boolean reportedFailure = false;
        while (!closed && daemon.isAlive()) {
            try (Control query = connectControl(); Control events = connectControl()) {
                query.socket.setSoTimeout(3500);
                events.command("SETEVENTS EXTENDED STREAM STATUS_CLIENT");
                List<String> current = query.command("GETINFO status/bootstrap-phase");
                for (String line : current) {
                    Matcher match = PROGRESS.matcher(line);
                    if (match.find()) progress = Math.max(progress, Integer.parseInt(match.group(1)));
                }
                circuitReady = query.command("GETINFO status/circuit-established")
                        .contains("status/circuit-established=1");
                queries = query;
                watcher = events;
                eventsReady = true;
                reportedFailure = false;
                Diagnostics.event("Tor", "Подключён канал управления");
                updateStatus();
                events.socket.setSoTimeout(0);
                readEvents(events);
                if (!closed && daemon.isAlive()) Diagnostics.event("Tor", "Канал управления закрылся");
            } catch (IOException | RuntimeException e) {
                if (!closed && !reportedFailure && (eventsReady || progress >= 100)) {
                    Diagnostics.failure("Tor", "Подключение канала управления", e);
                    reportedFailure = true;
                }
            } finally {
                watcher = null;
                queries = null;
                eventsReady = false;
            }
            if (!closed && daemon.isAlive()) {
                updateStatus();
                SystemClock.sleep(1200);
            }
        }
    }

    private Control connectControl() throws IOException {
        byte[] bytes = java.nio.file.Files.readAllBytes(cookieFile.toPath());
        if (bytes.length != 32) throw new IOException("Tor control cookie unavailable");
        LocalSocket socket = connect(controlFile);
        socket.setSoTimeout(2800);
        Control connection = new Control(socket);
        try {
            StringBuilder hex = new StringBuilder(64);
            for (byte b : bytes) hex.append(String.format(Locale.ROOT, "%02x", b & 255));
            connection.command("AUTHENTICATE " + hex);
            return connection;
        } catch (IOException e) {
            connection.close();
            throw e;
        }
    }

    private void readEvents(Control events) throws IOException {
        Map<String, Target> streams = new LinkedHashMap<String, Target>(256, 0.75f, true) {
            private static final long serialVersionUID = 1L;

            protected boolean removeEldestEntry(Map.Entry<String, Target> entry) {
                return size() > 2000;
            }
        };
        for (String line; !closed && (line = events.lines.readLine()) != null;) {
            if (readClientStatus(line) || !line.startsWith("650 STREAM ")) continue;
            String[] fields = line.split(" ", 7);
            if (fields.length < 6) continue;
            String id = fields[2];
            String state = fields[3];
            if ("NEW".equals(state)) {
                Matcher matcher = USER.matcher(line);
                if (matcher.find()) {
                    int port = fields[5].lastIndexOf(':');
                    if (port > 0) {
                        Target target = targets.get(targetKey(matcher.group(1), fields[5].substring(0, port)));
                        if (target != null) streams.put(id, target);
                    }
                }
                continue;
            }
            if ("FAILED".equals(state) || "CLOSED".equals(state)) streams.remove(id);
            if (!"SUCCEEDED".equals(state)) continue;
            Target target = streams.remove(id);
            if (target == null) continue;
            if (target.host.endsWith(".onion")) {
                target.publish(null, null, "Onion · без выходного узла");
                continue;
            }
            String circuit = fields[4];
            if (!circuit.matches("[1-9][0-9]*")) {
                target.publish(null, null, "Выходной узел неизвестен");
                continue;
            }
            try {
                exitLookups.execute(() -> reportExit(circuit, target));
            } catch (RejectedExecutionException ignored) {
                target.publish(null, null, "Данные об узле недоступны");
            }
        }
    }

    private void reportExit(String circuit, Target target) {
        try {
            Exit exit = exit(circuit);
            if (exit != null) {
                target.publish(exit.country, exit.ip, exit.country == null ? "Страна неизвестна" : null);
            } else {
                target.publish(null, null, "Выходной узел неизвестен");
            }
        } catch (IOException e) {
            target.publish(null, null, "Данные об узле недоступны");
        }
    }

    private static String targetKey(String token, String target) {
        if (target.startsWith("[") && target.endsWith("]")) {
            target = target.substring(1, target.length() - 1);
        }
        if (target.indexOf(':') >= 0 && InetAddresses.isNumericAddress(target)) {
            target = InetAddresses.parseNumericAddress(target).getHostAddress();
        }
        return token + "|" + target.toLowerCase(Locale.ROOT);
    }

    private Exit exit(String circuit) throws IOException {
        Exit known = exits.get(circuit);
        if (known != null && SystemClock.elapsedRealtime() - known.time < 90_000) return known;
        Control query = queries;
        if (query == null) return null;
        String fingerprint = null;
        for (String line : query.command("GETINFO circuit-status")) {
            String[] fields = line.split(" ", 4);
            if (fields.length < 3 || !fields[0].equals(circuit) || !fields[1].equals("BUILT")) continue;
            String path = fields[2];
            Matcher relay = FINGERPRINT.matcher(path.substring(path.lastIndexOf(',') + 1));
            if (relay.find()) fingerprint = relay.group();
            break;
        }
        if (fingerprint == null) return null;
        String ip = null;
        for (String line : query.command("GETINFO ns/id/" + fingerprint)) {
            if (!line.startsWith("r ")) continue;
            String[] cells = line.split(" ");
            if (cells.length >= 8) ip = cells[cells.length - 3];
            break;
        }
        if (ip == null || !ip.matches("[0-9.]+")) return null;
        String country = null;
        for (String line : query.command("GETINFO ip-to-country/" + ip)) {
            String answer = line.substring(line.lastIndexOf('=') + 1).trim();
            if (answer.matches("[a-zA-Z]{2}")) country = answer.toUpperCase(Locale.ROOT);
        }
        Exit exit = new Exit(country, ip);
        exits.put(circuit, exit);
        return exit;
    }

    private static LocalSocket connect(File file) throws IOException {
        LocalSocket socket = new LocalSocket();
        try {
            socket.connect(new LocalSocketAddress(file.getAbsolutePath(), LocalSocketAddress.Namespace.FILESYSTEM));
            return socket;
        } catch (IOException e) {
            socket.close();
            throw e;
        }
    }

    LocalSocket connectTarget(Target target, String token, String ip, String host, int port,
                              int timeout, SocketRegistration registration) throws IOException {
        long started = SystemClock.elapsedRealtime();
        Process process = daemon;
        if (closed || process == null || !process.isAlive()) throw new IOException("Tor starting");
        targets.putIfAbsent(targetKey(token, target.host), target);
        LocalSocket socket = connect(socksFile);
        try {
            registration.opened(socket);
            SocksReply reply = new SocksReply(socket, registration, timeout);
            OutputStream out = socket.getOutputStream();
            out.write(new byte[]{5, 1, 2});
            byte[] method = reply.read(2);
            if (method[0] != 5 || method[1] != 2) throw new IOException("SOCKS authentication unavailable");
            byte[] identifier = token.getBytes(StandardCharsets.US_ASCII);
            out.write(1);
            out.write(identifier.length);
            out.write(identifier);
            out.write(new byte[]{1, 'x'});
            byte[] auth = reply.read(2);
            if (auth[0] != 1 || auth[1] != 0) throw new IOException("SOCKS authentication failed");

            out.write(new byte[]{5, 1, 0});
            if (!host.isEmpty()) {
                byte[] name = host.getBytes(StandardCharsets.US_ASCII);
                out.write(3);
                out.write(name.length);
                out.write(name);
            } else {
                byte[] address = InetAddresses.parseNumericAddress(ip).getAddress();
                out.write(address.length == 4 ? 1 : 4);
                out.write(address);
            }
            out.write(new byte[]{(byte) (port >> 8), (byte) port});
            byte[] header = reply.read(4);
            if (header[0] != 5 || header[2] != 0) throw new IOException("Invalid SOCKS response");
            if (header[1] != 0) {
                int code = header[1] & 255;
                Diagnostics.event("Tor", "SOCKS вернул ошибку · код " + code);
                throw new SocksFailure(code);
            }
            int addressLength;
            switch (header[3]) {
                case 1: addressLength = 4; break;
                case 3: addressLength = reply.read(1)[0] & 255; break;
                case 4: addressLength = 16; break;
                default: throw new IOException("Invalid SOCKS response");
            }
            reply.read(addressLength + 2);
            target.connected(started);
            return socket;
        } catch (IOException | RuntimeException e) {
            closeQuietly(socket);
            if (e instanceof SocketTimeoutException) Diagnostics.event("Tor", "Истекло время ожидания SOCKS");
            throw e;
        }
    }

    LocalSocket connectCountryTarget(Target target, String token, String ip, String host, int port,
                                     int timeout, SocketRegistration registration) throws IOException {
        return connectCountryTarget(target, token, ip, host, port, timeout, registration, exitCountry);
    }

    private LocalSocket connectCountryTarget(Target target, String token, String ip, String host, int port,
                                             int timeout, SocketRegistration registration, String country) throws IOException {
        if (country == null || host.endsWith(".exit")) throw new ExitCountryFailure();
        // Each verification must be tied to this stream, even for concurrent connections to the same host.
        String probeToken = token.substring(0, Math.min(16, token.length())) + UUID.randomUUID().toString().replace("-", "");
        String key = targetKey(probeToken, target.host);
        LocalSocket socket = null;
        try {
            socket = connectTarget(target, probeToken, ip, host, port, timeout, registration);
            target.requireCountry(country, registration);
            registration.check();
            target.accept();
            return socket;
        } catch (IOException | RuntimeException e) {
            closeQuietly(socket);
            throw e;
        } finally {
            targets.remove(key);
        }
    }

    // The caller starts a separate Tor process for this survey. Its exit selection does not
    // affect the process that carries apps' traffic.
    boolean measureExitCountries(ExitLatency.Survey survey) throws IOException {
        try (Control control = connectControl()) {
            Set<String> countries = availableExitCountries(control, survey);
            survey.total = countries.size();
            boolean measured = false;
            for (String country : countries) {
                survey.check();
                try {
                    control.command("SETCONF ExitNodes={" + country.toLowerCase(Locale.ROOT) + "}");
                    Target target = new Target(TorCheck.HOST, (code, ip, message) -> {}, false);
                    try (LocalSocket socket = connectCountryTarget(target, "ping", "", TorCheck.HOST,
                            443, 8_000, survey, country)) {
                        measured = true;
                    }
                } catch (IOException failedCountry) {
                    survey.check();
                }
                survey.completed++;
            }
            return measured;
        }
    }

    private Set<String> availableExitCountries(Control control, SocketRegistration registration) throws IOException {
        Set<String> countries = new TreeSet<>();
        StringBuilder lookup = new StringBuilder("GETINFO");
        String address = null;
        for (String line : control.command("GETINFO ns/all")) {
            if (line.startsWith("r ")) {
                String[] cells = line.split(" ");
                address = cells.length >= 8 ? cells[cells.length - 3] : null;
            } else if (address != null && line.startsWith("s ")) {
                String flags = line + " ";
                if (flags.contains(" Exit ") && flags.contains(" Running ") && flags.contains(" Valid ")
                        && !flags.contains(" BadExit ") && InetAddresses.isNumericAddress(address)) {
                    lookup.append(" ip-to-country/").append(address);
                }
                address = null;
                if (lookup.length() >= 2048) {
                    registration.check();
                    appendCountries(countries, control.command(lookup.toString()));
                    lookup.setLength("GETINFO".length());
                }
            }
        }
        registration.check();
        if (lookup.length() > "GETINFO".length()) appendCountries(countries, control.command(lookup.toString()));
        return countries;
    }

    private static void appendCountries(Set<String> countries, List<String> replies) {
        for (String line : replies) {
            int separator = line.indexOf('=');
            String country = separator < 0 ? null : Rules.countryCode(line.substring(separator + 1));
            if (country != null) countries.add(country);
        }
    }

    private static final class SocksReply {
        private final long deadline;
        private final InputStream stream;
        private final SocketRegistration registration;
        private final StructPollfd[] pollSocket = {new StructPollfd()};

        SocksReply(LocalSocket socket, SocketRegistration registration, int timeout) throws IOException {
            this.registration = registration;
            stream = socket.getInputStream();
            deadline = SystemClock.elapsedRealtime() + timeout;
            pollSocket[0].fd = socket.getFileDescriptor();
            pollSocket[0].events = (short) OsConstants.POLLIN;
        }

        byte[] read(int length) throws IOException {
            byte[] data = new byte[length];
            for (int offset = 0; offset < length;) {
                registration.check();
                long wait = deadline - SystemClock.elapsedRealtime();
                if (wait <= 0) throw new SocketTimeoutException("Tor SOCKS connection timed out");
                try {
                    if (Os.poll(pollSocket, (int) Math.min(1000, wait)) == 0) continue;
                } catch (ErrnoException e) {
                    if (e.errno == OsConstants.EINTR) continue;
                    throw new IOException("Could not wait for Tor SOCKS response", e);
                }
                int count = stream.read(data, offset, length - offset);
                if (count < 0) throw new EOFException("Tor closed the SOCKS connection");
                offset += count;
            }
            return data;
        }
    }

    static String readLine(InputStream input, int limit) throws IOException {
        ByteArrayOutputStream line = new ByteArrayOutputStream(180);
        while (line.size() <= limit) {
            int b = input.read();
            if (b == -1) throw new IOException("Unexpected EOF");
            if (b == '\n') return line.toString("UTF-8");
            if (b != '\r') line.write(b);
        }
        throw new IOException("Invalid relay header");
    }

    static void transfer(InputStream in, OutputStream out) throws IOException {
        byte[] buffer = new byte[16 * 1024];
        for (int count; (count = in.read(buffer)) != -1;) out.write(buffer, 0, count);
    }

    @Override public synchronized void close() {
        closed = true;
        exitLookups.shutdownNow();
        closeQuietly(watcher);
        closeQuietly(queries);
        if (daemon != null) daemon.destroy();
    }

    void awaitExit() throws IOException {
        Process process = daemon;
        if (process == null) return;
        try {
            if (!process.waitFor(1800, TimeUnit.MILLISECONDS)) {
                process.destroyForcibly();
                if (!process.waitFor(1800, TimeUnit.MILLISECONDS)) throw new IOException("Tor process did not exit");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Waiting for Tor was interrupted", e);
        }
    }

    static void closeQuietly(Closeable closeable) {
        if (closeable == null) return;
        try { closeable.close(); } catch (IOException ignored) {}
    }

    private static final class Control implements Closeable {
        final LocalSocket socket;
        final BufferedReader lines;

        Control(LocalSocket socket) throws IOException {
            this.socket = socket;
            lines = new BufferedReader(new InputStreamReader(socket.getInputStream(), StandardCharsets.UTF_8));
        }

        List<String> command(String cmd) throws IOException {
            socket.getOutputStream().write((cmd + "\r\n").getBytes(StandardCharsets.US_ASCII));
            List<String> reply = new ArrayList<>();
            for (String line; (line = lines.readLine()) != null;) {
                if (line.startsWith("650 ")) continue;
                if (!line.startsWith("250") || line.length() < 4) throw new IOException("Tor control command failed");
                char separator = line.charAt(3);
                String value = line.substring(4);
                if (separator == '+') {
                    while ((line = lines.readLine()) != null && !line.equals(".")) {
                        reply.add(line.startsWith("..") ? line.substring(1) : line);
                    }
                } else if (!value.equals("OK")) {
                    reply.add(value);
                }
                if (separator == ' ') return reply;
            }
            throw new IOException("Tor closed control connection");
        }

        @Override public void close() throws IOException { socket.close(); }
    }
}
