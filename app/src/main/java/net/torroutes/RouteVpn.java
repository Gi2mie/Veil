package net.torroutes;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.content.pm.ServiceInfo;
import android.content.res.Configuration;
import android.net.ConnectivityManager;
import android.net.InetAddresses;
import android.net.LocalServerSocket;
import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.VpnService;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructPollfd;
import android.util.Log;
import android.widget.Toast;

import java.io.BufferedReader;
import java.io.Closeable;
import java.io.EOFException;
import java.io.File;
import java.io.FileDescriptor;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

public final class RouteVpn extends VpnService {
    static final String START = "net.torroutes.START";
    static final String STOP = "net.torroutes.STOP";
    static final String RECONNECT = "net.torroutes.RECONNECT";
    static final String APPLY_RULES = "net.torroutes.APPLY_RULES";
    static final String ROTATE_APP = "net.torroutes.ROTATE_APP";
    static final String ROTATE_SITE = "net.torroutes.ROTATE_SITE";
    static final String ROTATE_TARGET = "target";
    private static final String ROTATE_FOREGROUND_APP = "net.torroutes.ROTATE_FOREGROUND_APP";
    private static final String ROTATE_SESSION = "session";
    private static final String CHANNEL = "routes";
    private static final int NOTICE = 42;
    private static final long NOTICE_REFRESH_MS = 2_000;
    private static final ScheduledExecutorService TOR_WORK = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "routes-tor-lifecycle");
        thread.setDaemon(true);
        return thread;
    });

    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Session active;
    // Only the main thread installs, cancels or commits a replacement.
    private Session replacement;
    private static volatile RouteVpn runningService;
    private final Runnable refreshWidget = () -> VeilWidget.refresh(this);

    @Override public void onCreate() {
        super.onCreate();
        new Rules(this).loadModes();
        runningService = this;
        Traffic.addVpnListener(refreshWidget);
    }

    @Override public void onConfigurationChanged(Configuration configuration) {
        super.onConfigurationChanged(configuration);
        refreshLabels();
        VeilWidget.refresh(this);
    }

    static void refreshLabels() {
        RouteVpn service = runningService;
        if (service == null || service.active == null) return;
        NotificationManager notices = service.createNoticeChannel();
        notices.notify(NOTICE, service.notification(Traffic.status));
    }

    static CompletableFuture<ConnectionCheck.Result> checkConnection(Consumer<ConnectionCheck.Stage> onStage) {
        onStage.accept(ConnectionCheck.Stage.VPN);
        RouteVpn service = runningService;
        Session session = service == null ? null : service.active;
        if (session != null) return session.checkConnection(onStage);
        return CompletableFuture.completedFuture(new ConnectionCheck.Result("выключен", "ожидает VPN", "пропущен"));
    }

    static boolean hasPendingRules(Rules rules) {
        RouteVpn service = runningService;
        Session session = service == null ? null : service.active;
        return session != null && !session.routing.equals(rules.routingState());
    }

    static Rules.RoutingState activeRouting() {
        RouteVpn service = runningService;
        Session current = service == null ? null : service.active;
        return current == null ? null : current.routing;
    }

    static <T> T githubViaTor(String host, TorCheck.Request<T> request) throws IOException {
        RouteVpn service = runningService;
        Session session = service == null ? null : service.active;
        if (session == null || !Traffic.capturing || Traffic.onlineSince == 0)
            throw new IOException("Tor unavailable");
        return session.fetchRelease(host, request);
    }

    static boolean applyingRules() {
        RouteVpn service = runningService;
        return service != null && service.replacement != null;
    }

    static boolean captureFailed() {
        RouteVpn service = runningService;
        Session session = service == null ? null : service.active;
        return session != null && session.nativeDead;
    }

    static boolean hasActiveRule(String key, boolean app) {
        RouteVpn service = runningService;
        Session session = service == null ? null : service.active;
        return session != null && session.hasActiveRule(key, app);
    }

    static ExitLatency.Survey currentSurvey() {
        RouteVpn service = runningService;
        Session session = service == null ? null : service.active;
        return session == null ? null : session.survey;
    }

    static ExitLatency.Survey measureExitLatency() {
        RouteVpn service = runningService;
        Session session = service == null ? null : service.active;
        return session == null ? null : session.measureExitLatency();
    }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? "" : intent.getAction();
        if (STOP.equals(action)) {
            stopRoutes("Отключено");
            return START_NOT_STICKY;
        }
        if (APPLY_RULES.equals(action)) {
            Session previous = active;
            if (previous == null) stopSelf();
            else if (replacement == null && (previous.captureReady || previous.nativeDead)
                    && (previous.nativeDead || hasPendingRules(previous.rules))) {
                Session next = new Session();
                replacement = next;
                new Thread(next::start, "routes-apply").start();
            }
            return START_NOT_STICKY;
        }
        if (RECONNECT.equals(action)) {
            Session session = active;
            if (session != null) session.queueTor(true);
            else stopSelf();
            return START_NOT_STICKY;
        }
        if (ROTATE_APP.equals(action) || ROTATE_SITE.equals(action)) {
            Session session = active;
            String selected = intent.getStringExtra(ROTATE_TARGET);
            if (session != null && selected != null) session.rotate(selected, ROTATE_APP.equals(action));
            if (session == null) stopSelf();
            return START_NOT_STICKY;
        }
        if (ROTATE_FOREGROUND_APP.equals(action)) {
            Session session = active;
            if (session == null) stopSelf();
            else session.rotateFromNotice(intent);
            return START_NOT_STICKY;
        }
        if (!START.equals(action) || active != null) return START_NOT_STICKY;
        if (VpnService.prepare(this) != null) {
            stopRoutes("Нужно разрешение Android на VPN");
            return START_NOT_STICKY;
        }
        createNoticeChannel();
        Traffic.beginSession();
        Session session = new Session();
        active = session;
        Traffic.clear();
        Traffic.canReconnect = false;
        Traffic.updateVpn(true, false, "Запускаем VPN…");
        try {
            if (Build.VERSION.SDK_INT >= 34) {
                startForeground(NOTICE, notification(Traffic.status), ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE);
            } else {
                startForeground(NOTICE, notification(Traffic.status));
            }
        } catch (RuntimeException e) {
            Log.w("TorRoutes", "Foreground start failed", e);
            stopRoutes("Android не запустил VPN");
            return START_NOT_STICKY;
        }
        main.post(session.pollForegroundNotice);
        new Thread(session::start, "routes-start").start();
        return START_NOT_STICKY;
    }

    private Notification notification(String status) {
        Context localized = AppLanguage.wrap(this);
        int flags = PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT;
        PendingIntent open = PendingIntent.getActivity(this, 1, new Intent(this, MainActivity.class), flags);
        PendingIntent stop = PendingIntent.getService(this, 2, new Intent(this, RouteVpn.class).setAction(STOP), flags);
        String connection = UiMessages.display(localized, status);
        Notification.Builder builder = new Notification.Builder(this, CHANNEL)
                .setContentTitle(getString(R.string.veil_name)).setContentText(connection)
                .setSmallIcon(R.drawable.ic_tor_tile).setContentIntent(open)
                .setOngoing(true).setOnlyAlertOnce(true).setVisibility(Notification.VISIBILITY_PRIVATE);
        Session session = active;
        if (session != null && !Traffic.privateMode) {
            Scope scope = session.noticeScope;
            if (scope != null) {
                long millis = session.noticeLatency;
                String latency = millis == 0 ? localized.getString(R.string.waiting_traffic)
                        : localized.getString(R.string.notice_tcp_latency, millis);
                String details = localized.getString(R.string.notice_app_status, scope.label, latency);
                builder.setContentText(details)
                        .setStyle(new Notification.BigTextStyle().bigText(details + "\n" + connection));
                if (session.noticeCanRotate) {
                    Uri address = new Uri.Builder().scheme("veil").authority("rotate-app")
                            .appendPath(session.tokenSalt).appendPath(scope.key).build();
                    Intent rotate = new Intent(this, RouteVpn.class).setAction(ROTATE_FOREGROUND_APP)
                            .setData(address).putExtra(ROTATE_TARGET, scope.key).putExtra(ROTATE_SESSION, session.tokenSalt);
                    PendingIntent changeExit = PendingIntent.getService(this, 3, rotate, flags);
                    Notification.Action.Builder exit = new Notification.Action.Builder(null,
                            localized.getText(R.string.new_exit), changeExit);
                    if (Build.VERSION.SDK_INT >= 31) exit.setAuthenticationRequired(true);
                    builder.addAction(exit.build());
                }
            } else if (session.noticeNeedsAccess) {
                Intent access = ForegroundApp.usageAccessIntent();
                ResolveInfo settings = getPackageManager().resolveActivity(access, PackageManager.MATCH_SYSTEM_ONLY);
                if (settings != null && settings.activityInfo != null) {
                    access.setClassName(settings.activityInfo.packageName, settings.activityInfo.name);
                    PendingIntent grant = PendingIntent.getActivity(this, 4, access, flags);
                    builder.addAction(new Notification.Action.Builder(null,
                            localized.getText(R.string.notice_usage_access), grant).build());
                }
            }
        }
        return builder.addAction(new Notification.Action.Builder(null,
                localized.getText(R.string.disconnect), stop).build()).build();
    }

    private NotificationManager createNoticeChannel() {
        NotificationManager notices = getSystemService(NotificationManager.class);
        String name = AppLanguage.wrap(this).getString(R.string.notice_channel);
        notices.createNotificationChannel(new NotificationChannel(CHANNEL, name, NotificationManager.IMPORTANCE_LOW));
        return notices;
    }

    private void stopRoutes(String status) {
        if (replacement != null) {
            replacement.close();
            replacement = null;
        }
        Session previous = active;
        active = null;
        if (previous != null) previous.close();
        Traffic.canReconnect = false;
        Traffic.updateVpn(false, false, status);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void commitReplacement(Session next) {
        if (replacement != next) return;
        replacement = null;
        Session previous = active;
        active = next;
        previous.close();
        Traffic.clear();
        Traffic.canReconnect = false;
        Traffic.updateVpn(true, false, "Запускаем VPN…");
        getSystemService(NotificationManager.class).notify(NOTICE, notification(Traffic.status));
        main.post(next.pollForegroundNotice);
        new Thread(next::startCapture, "routes-capture").start();
    }

    @Override public void onRevoke() {
        main.post(() -> stopRoutes("Разрешение VPN отозвано"));
    }

    @Override public void onDestroy() {
        if (runningService == this) runningService = null;
        if (active != null) stopRoutes("Отключено");
        Traffic.removeVpnListener(refreshWidget);
        super.onDestroy();
    }

    private static final class Scope {
        final String key;
        final String label;
        final int mode;
        final String country;
        final boolean uniquePackage;
        final Semaphore streams = new Semaphore(72);
        final Semaphore openingTor = new Semaphore(20);

        Scope(String key, String label, int mode, String country, boolean uniquePackage) {
            this.key = key;
            this.label = label;
            this.mode = mode;
            this.country = country;
            this.uniquePackage = uniquePackage;
        }
    }

    private static final class Rotation {
        final long number;
        final String previousCountry;
        final Map<String, ExitChoice> choices = new HashMap<>();

        Rotation(long number, String previousCountry) {
            this.number = number;
            this.previousCountry = previousCountry;
        }
    }

    private static final class ExitChoice {
        final AtomicBoolean selecting = new AtomicBoolean();
        final CompletableFuture<String> token = new CompletableFuture<>();

        String awaitToken() throws IOException {
            try {
                return token.get(52, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Tor route selection interrupted", e);
            } catch (ExecutionException | TimeoutException e) {
                throw new IOException("Tor route selection unavailable", e);
            }
        }
    }

    private static final class TorFlow implements TorEngine.SocketRegistration {
        boolean failedOpening; // guarded by rotationLock
        final Scope scope;
        final String name;
        final LocalSocket client;
        private volatile boolean cancelled;
        private LocalSocket remote;

        TorFlow(Scope scope, String name, LocalSocket client) {
            this.scope = scope;
            this.name = name;
            this.client = client;
        }

        @Override public synchronized void opened(LocalSocket socket) throws IOException {
            if (cancelled) throw new IOException("Tor route rotated");
            remote = socket;
        }

        @Override public void check() throws IOException {
            if (cancelled || Thread.currentThread().isInterrupted()) throw new EOFException("Flow cancelled");
            FileDescriptor fd = client.getFileDescriptor();
            if (fd == null || !fd.valid()) throw new EOFException("Flow closed");
            StructPollfd poll = new StructPollfd();
            poll.fd = fd;
            try {
                Os.poll(new StructPollfd[]{poll}, 0);
            } catch (ErrnoException e) {
                if (e.errno == OsConstants.EINTR) return;
                throw new IOException("Cannot check client flow", e);
            }
            if ((poll.revents & (OsConstants.POLLHUP | OsConstants.POLLERR | OsConstants.POLLNVAL)) != 0) {
                throw new EOFException("Flow closed");
            }
        }

        synchronized void discardRemote() {
            disconnect(remote);
            remote = null;
        }

        synchronized void cancel() {
            cancelled = true;
            disconnect(client);
            discardRemote();
        }

        private static void disconnect(LocalSocket socket) {
            if (socket == null) return;
            try { socket.shutdownInput(); } catch (IOException ignored) {}
            try { socket.shutdownOutput(); } catch (IOException ignored) {}
            TorEngine.closeQuietly(socket);
        }
    }

    private interface Shutdown {
        void run() throws IOException;
    }

    private final class Session implements Closeable {
        private static final int MAX_COUNTRY_ENGINES = 3;
        private static final int COUNTRY_OPEN_TIMEOUT_MS = 20_000;
        private static final String CONFLICTING_COUNTRIES = "-";
        private final String relayName = "torroutes." + UUID.randomUUID().toString().replace("-", "");
        private final String tokenSalt = UUID.randomUUID().toString();
        private final Map<Integer, Scope> scopes = new ConcurrentHashMap<>();
        private final Object rotationLock = new Object();
        private final Map<String, Rotation> appRotations = new HashMap<>();
        private final Map<String, Rotation> siteRotations = new HashMap<>();
        private final Set<TorFlow> torFlows = new java.util.HashSet<>();
        private long rotationCount;
        private final Scope unknown = new Scope("unknown", "Приложение не определено", Rules.ALL, null, false);
        private final Set<Closeable> pipes = Collections.newSetFromMap(new ConcurrentHashMap<>());
        private final ExecutorService workers = Executors.newCachedThreadPool();
        private final ForegroundApp foregroundApp = new ForegroundApp(RouteVpn.this);
        private final Runnable pollForegroundNotice = this::pollForegroundNotice;
        private Scope noticeScope;
        private long noticeLatency;
        private boolean noticeCanRotate;
        private boolean noticeNeedsAccess;
        private final ConnectivityManager networkManager = getSystemService(ConnectivityManager.class);
        private final Rules rules = new Rules(RouteVpn.this);
        private final SessionUsage usage = Traffic.usage;
        private final Rules.RoutingState routing = rules.routingState();
        private final Set<String> domains = routing.domains;
        private final Rules.ExitCountries exitCountries = routing.countries;
        private final boolean hasSiteCountry = domains.stream().anyMatch(site -> exitCountries.forSite(site) != null);
        private final LinkedHashMap<String, CountryEngine> countryEngines = new LinkedHashMap<>(4, 0.75f, true);
        private final Map<String, Long> countryRetryAfter = new HashMap<>();
        private final Semaphore openingCountry = new Semaphore(32);
        private BridgeProfile countryProfile;
        private volatile long countryRevision;
        private volatile boolean hasAppCountry;
        private final File setup = new File(getFilesDir(), "tun-" + relayName.substring(relayName.length() - 12));
        private volatile TorEngine tor;
        private volatile ExternalTor externalTor;
        private volatile TorAttempt torAttempt;
        private volatile boolean closed;
        private volatile boolean nativeDead;
        private volatile boolean captureReady;
        private final CountDownLatch packetStarted = new CountDownLatch(1);
        private volatile boolean networkUp = true;
        private volatile boolean networkChanging;
        private volatile Network underlying;
        private Network reportedNetwork;
        private volatile long networkRevision;
        private ScheduledFuture<?> networkRecovery;
        private volatile String torMessage = "Tor запускается…";
        private final AtomicBoolean torQueued = new AtomicBoolean();
        private boolean networkCallbackRegistered;
        private final Runnable checkPhysicalNetwork = new Runnable() {
            @Override public void run() {
                if (closed) return;
                refreshPhysicalNetwork();
                if (!closed) main.postDelayed(this, networkPollDelay());
            }
        };
        private final ConnectivityManager.NetworkCallback networkChanges = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network network) {
                main.post(Session.this::refreshPhysicalNetwork);
            }

            @Override public void onLost(Network network) {
                main.post(Session.this::refreshPhysicalNetwork);
            }

            @Override public void onCapabilitiesChanged(Network network, NetworkCapabilities capabilities) {
                main.post(Session.this::refreshPhysicalNetwork);
            }
        };
        private volatile ParcelFileDescriptor tun;
        private LocalServerSocket server;
        private Process nativeProcess;

        private void pollForegroundNotice() {
            if (closed || active != this) return;
            if (Traffic.privateMode) {
                noticeScope = null;
                main.postDelayed(pollForegroundNotice, 10_000);
                return;
            }
            workers.execute(() -> {
                ForegroundApp.State state = foregroundApp.read();
                main.post(() -> {
                    if (closed || active != this) return;
                    showForegroundNotice(state);
                    main.postDelayed(pollForegroundNotice, Traffic.powerSaving ? 10_000 : NOTICE_REFRESH_MS);
                });
            });
        }

        private void showForegroundNotice(ForegroundApp.State state) {
            Scope selected = null;
            long latency = 0;
            if (state.packageName != null && captureReady && !nativeDead) {
                for (Scope scope : scopes.values()) {
                    // A UID shared by packages cannot supply an app-specific measurement or rotation.
                    if (!scope.uniquePackage || !scope.key.equals(state.packageName)) continue;
                    latency = Traffic.latestLatency(scope.key);
                    if (scope.mode == Rules.ALL || latency > 0) selected = scope;
                    break;
                }
            }
            boolean canRotate = selected != null && canRotateForeground();
            if (noticeScope == selected && noticeLatency == latency && noticeCanRotate == canRotate
                    && noticeNeedsAccess == state.needsAccess) return;
            noticeScope = selected;
            noticeLatency = latency;
            noticeCanRotate = canRotate;
            noticeNeedsAccess = state.needsAccess;
            getSystemService(NotificationManager.class).notify(NOTICE, notification(Traffic.status));
        }

        private boolean canRotateForeground() {
            TorEngine engine = tor;
            return !nativeDead && networkUp && !networkChanging && !torQueued.get()
                    && externalTor == null && engine != null && engine.networkReady();
        }

        private volatile ExitLatency.Survey survey;

        private synchronized ExitLatency.Survey measureExitLatency() {
            if (survey != null && !survey.done) return survey;
            BridgeProfile profile = countryProfile;
            if (profile == null || !canRotateForeground()) return null;
            long revision = networkRevision;
            TorEngine engine = tor;
            return survey = new ExitLatency.Survey(getApplicationContext(), profile,
                    () -> isCheckCurrent(revision, engine, null), this::prepareAutomaticExit);
        }

        // Warm up independently. An automatic choice must not block an ordinary Tor stream
        // while its country client is starting (or restarting after being idle).
        private synchronized boolean prepareAutomaticExit(ExitLatency.Survey round) {
            String country = round.fastest();
            if (survey != round || country == null || !canRotateForeground()) return false;
            CountryEngine existing = countryEngines.get(country);
            if (existing != null) return existing.engine.networkReady();
            try {
                releaseCountry(acquireCountry(country));
            } catch (IOException unavailable) {
                // Keep default Tor until a country slot is available.
            }
            return false;
        }

        private void rotateFromNotice(Intent intent) {
            String selected = intent.getStringExtra(ROTATE_TARGET);
            if (!tokenSalt.equals(intent.getStringExtra(ROTATE_SESSION)) || noticeScope == null
                    || !noticeScope.key.equals(selected) || !canRotateForeground()) return;
            rotate(selected, true);
            noticeLatency = 0;
            getSystemService(NotificationManager.class).notify(NOTICE, notification(Traffic.status));
        }

        private final class CountryEngine {
            final String country;
            final TorEngine engine;
            volatile boolean retired;
            int users;
            ScheduledFuture<?> idle;
            ScheduledFuture<?> bootstrapTimeout;

            CountryEngine(String country, BridgeProfile profile) {
                this.country = country;
                engine = new TorEngine(RouteVpn.this, profile, (text, ready) -> {
                    if (ready && !retired) Diagnostics.event("Tor", "Цепочка для страны " + country + " готова");
                }, () -> retireCountry(this, true), country);
            }
        }

        void start() {
            try {
                Builder builder = new Builder().setSession(getString(R.string.veil_name)).setMtu(1500)
                        .addAddress("10.231.90.2", 30).addAddress("fd74:6f72:1::2", 64)
                        .addRoute("0.0.0.0", 0).addRoute("::", 0)
                        .addDnsServer("10.231.90.1").addDnsServer("fd74:6f72:1::1");
                PackageManager pm = getPackageManager();
                Set<String> browsers = domains.isEmpty() ? Collections.emptySet() : rules.browsers();
                for (Map.Entry<String, Integer> appMode : routing.appModes(browsers).entrySet()) {
                    String packageName = appMode.getKey();
                    int mode = appMode.getValue();
                    if (mode == Rules.DOMAINS && domains.isEmpty()) continue;
                    if (Rules.isExcluded(packageName)) continue;
                    try {
                        ApplicationInfo app = pm.getApplicationInfo(packageName, 0);
                        builder.addAllowedApplication(packageName);
                        Scope previous = scopes.get(app.uid);
                        String label = app.loadLabel(pm).toString();
                        String country = exitCountries.forApp(packageName);
                        String[] packages = pm.getPackagesForUid(app.uid);
                        boolean uniquePackage = packages != null && packages.length == 1 && packageName.equals(packages[0]);
                        if (country != null) hasAppCountry = true;
                        if (previous != null) {
                            label = previous.label + " / " + label;
                            packageName = previous.key + "+" + packageName;
                            if (previous.mode == Rules.ALL) mode = Rules.ALL;
                            if (country == null) country = previous.country;
                            else if (previous.country != null && !country.equals(previous.country)) {
                                country = CONFLICTING_COUNTRIES;
                            }
                        }
                        scopes.put(app.uid, new Scope(packageName, label, mode, country, uniquePackage && previous == null));
                    } catch (PackageManager.NameNotFoundException ignored) {
                        // An app can be uninstalled after it was selected.
                    }
                }
                if (scopes.isEmpty()) {
                    fail("Выбери приложение или добавь сайт в список");
                    return;
                }
                if (Build.VERSION.SDK_INT >= 29) builder.setMetered(false);
                synchronized (this) {
                    if (closed) return;
                    server = new LocalServerSocket(relayName);
                    setup.delete();
                    File helper = new File(getApplicationInfo().nativeLibraryDir, "libpacket.so");
                    nativeProcess = new ProcessBuilder(helper.getPath(), setup.getAbsolutePath(), relayName)
                            .redirectErrorStream(true).start();
                }
                // Wait off the main thread without holding the session lock needed by stopRoutes.
                awaitHelper();
                synchronized (this) {
                    if (closed) return;
                    // Android replaces the previous TUN on a successful establish().
                    tun = builder.establish();
                    if (tun == null) throw new IOException("VPN permission unavailable");
                }
                if (active != this) main.post(() -> commitReplacement(this));
                else startCapture();
            } catch (IOException | RuntimeException e) {
                Log.w("TorRoutes", "VPN initialization", e);
                fail("VPN не запустился");
            }
        }

        private void awaitHelper() throws IOException {
            for (int attempt = 0; attempt < 100; attempt++) {
                if (closed || !nativeProcess.isAlive()) break;
                if (setup.exists()) return;
                SystemClock.sleep(25);
            }
            throw new IOException("Packet helper did not open its socket");
        }

        private void startCapture() {
            try {
                if (closed) return;
                publishStatus();
                new Thread(this::accept, "routes-relay").start();
                new Thread(this::watchNative, "routes-packets").start();
                passTun();
                if (closed) return;
                if (!packetStarted.await(6, TimeUnit.SECONDS) || nativeDead) {
                    throw new IOException("Packet helper did not confirm capture");
                }
                if (closed) return;
                captureReady = true;
                followNetwork();
                if (networkUp) queueTor(false);
                else publishStatus();
            } catch (IOException | RuntimeException | InterruptedException e) {
                if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                if (closed) return;
                Log.w("TorRoutes", "Packet capture initialization", e);
                nativeDead = true;
                status("Сбой запуска · отключи и запусти VPN заново");
            }
        }

        private synchronized void followNetwork() {
            if (closed) return;
            underlying = physicalNetwork();
            networkUp = underlying != null;
            try {
                networkManager.registerDefaultNetworkCallback(networkChanges);
                networkCallbackRegistered = true;
            } catch (RuntimeException e) {
                Log.w("TorRoutes", "Cannot observe the default network", e);
            }
            reportNetwork(underlying);
            main.postDelayed(checkPhysicalNetwork, networkPollDelay());
        }

        private long networkPollDelay() {
            return Traffic.powerSaving && networkCallbackRegistered && networkUp ? 15_000 : 3_000;
        }

        @SuppressWarnings("deprecation")
        private Network physicalNetwork() {
            Network direct = networkManager.getActiveNetwork();
            Network best = null;
            int bestRank = -1;
            // A running per-app VPN can leave its default-network callback on the old transport.
            for (Network network : networkManager.getAllNetworks()) {
                NetworkCapabilities info = networkManager.getNetworkCapabilities(network);
                if (info == null || info.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
                        || !info.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                        || !info.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) continue;
                if (network.equals(direct)) return network;
                int rank = 0;
                if (info.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) rank = 3;
                else if (info.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) rank = 2;
                else if (info.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) rank = 1;
                if (rank > bestRank) {
                    best = network;
                    bestRank = rank;
                }
            }
            return best;
        }

        private void refreshPhysicalNetwork() {
            if (closed) return;
            Network next = physicalNetwork();
            switchNetwork(next);
            reportNetwork(next);
        }

        private synchronized void reportNetwork(Network network) {
            if (closed || network == null || !network.equals(underlying) || network.equals(reportedNetwork)) return;
            NetworkCapabilities capabilities = networkManager.getNetworkCapabilities(network);
            if (capabilities == null) return;
            reportedNetwork = network;
            if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                Diagnostics.event("Сеть", "Подключён Wi‑Fi");
            } else if (capabilities.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR)) {
                Diagnostics.event("Сеть", "Подключена мобильная сеть");
            }
        }

        private synchronized void switchNetwork(Network next) {
            if (closed || Objects.equals(underlying, next)) return;
            underlying = next;
            reportedNetwork = null;
            networkChanging = true;
            networkUp = next != null;
            resetCountryEngines(null);
            long revision = ++networkRevision;
            cancelRecovery();
            if (networkRecovery != null) networkRecovery.cancel(false);
            if (next != null) {
                networkRecovery = TOR_WORK.schedule(() -> {
                    synchronized (this) {
                        if (!closed && networkChanging && networkRevision == revision) queueTor(true);
                    }
                }, 800, TimeUnit.MILLISECONDS);
            }

            ExternalTor proxy = externalTor;
            if (proxy != null) proxy.invalidate();
            ArrayList<Closeable> oldSockets = new ArrayList<>(pipes);
            ArrayList<TorFlow> oldFlows;
            synchronized (rotationLock) {
                oldFlows = new ArrayList<>(torFlows);
                Traffic.clearTorHistory();
            }
            if (!oldSockets.isEmpty() || !oldFlows.isEmpty() || proxy != null) {
                workers.execute(() -> {
                    if (proxy != null) proxy.close();
                    oldFlows.forEach(TorFlow::cancel);
                    oldSockets.forEach(this::release);
                });
            }
            Diagnostics.event("Сеть", next == null ? "Основная сеть потеряна" : "Основная сеть изменилась");
            publishStatus();
        }

        void queueTor(boolean requested) {
            if (closed || nativeDead || !captureReady || !networkUp || !torQueued.compareAndSet(false, true)) return;
            if (requested) status("Переподключаем Tor…");
            TOR_WORK.execute(() -> {
                long revision;
                synchronized (this) {
                    revision = networkRevision;
                }
                try {
                    if (closed || nativeDead || !networkUp) return;
                    connectTor();
                } finally {
                    synchronized (this) {
                        if (networkUp && revision == networkRevision) networkChanging = false;
                        torQueued.set(false);
                    }
                    publishStatus();
                }
            });
        }

        private void connectTor() {
            resetCountryEngines(null);
            Rules.BridgeSettings settings = rules.bridgeSettings();
            if (settings.mode != BridgeProfile.ORBOT) closeExternalTor();
            try {
                if (settings.mode == BridgeProfile.ORBOT) startExternalTor();
                else startTor(new RecoveryPlan(settings));
            } catch (IllegalArgumentException e) {
                status("Проверь строки мостов в настройках");
            } catch (IOException e) {
                Log.w("TorRoutes", "Tor process initialization failed", e);
                status("Tor не запустился · можно переподключить");
            }
        }

        private void startExternalTor() throws IOException {
            ExternalTor proxy = new ExternalTor();
            TorEngine previous;
            synchronized (this) {
                if (closed || nativeDead) return;
                closeExternalTor();
                externalTor = proxy;
                previous = tor;
                cancelRecovery();
                tor = null;
            }
            synchronized (rotationLock) {
                if (!closed) Traffic.clearTorHistory();
                for (TorFlow flow : torFlows) flow.cancel();
                appRotations.clear();
                siteRotations.clear();
            }
            if (previous != null) {
                previous.close();
                previous.awaitExit();
            }
            status("Проверяем выход через Orbot…");
            verifyExternalTor(proxy);
        }

        private synchronized void closeExternalTor() {
            if (externalTor == null) return;
            externalTor.close();
            externalTor = null;
        }

        private boolean isCurrent(ExternalTor proxy) {
            return !closed && !nativeDead && externalTor == proxy;
        }

        private void verifyExternalTor(ExternalTor proxy) {
            if (!isCurrent(proxy)) return;
            try {
                workers.execute(() -> {
                    if (!isCurrent(proxy)) return;
                    try {
                        if (!getPackageManager().getApplicationInfo(ExternalTor.ORBOT_PACKAGE, 0).enabled) {
                            status("Включи Orbot и переподключи Tor");
                            return;
                        }
                        if (networkUp) {
                            proxy.verify(token("orbot-check"));
                            if (isCurrent(proxy)) {
                                proxy.verified = true;
                                status(ExternalTor.READY_STATUS);
                            }
                            return;
                        }
                    } catch (PackageManager.NameNotFoundException e) {
                        if (isCurrent(proxy)) status("Установи Orbot и переподключи Tor");
                        return;
                    } catch (ExternalTor.ProxyUnavailable e) {
                        if (isCurrent(proxy)) status("Ожидаем Orbot · SOCKS5 на порту 9050");
                    } catch (IOException e) {
                        if (isCurrent(proxy)) Diagnostics.failure("Orbot", "Проверка Tor-выхода", e);
                        if (isCurrent(proxy)) status("Ожидаем подтверждение выхода Tor через Orbot");
                    }
                    if (isCurrent(proxy)) {
                        TOR_WORK.schedule(() -> verifyExternalTor(proxy), 8, TimeUnit.SECONDS);
                    }
                });
            } catch (RejectedExecutionException ignored) {
                // VPN stopped before the verifier was scheduled.
            }
        }

        private void cancelRecovery() {
            TorAttempt old = torAttempt;
            torAttempt = null;
            if (old != null) old.cancelTimer();
        }

        // The engine callbacks enter the same serial queue as explicit reconnects.
        // The network revision also invalidates events that were already queued.
        private final class TorAttempt {
            final RecoveryPlan plan;
            final long revision = networkRevision;
            final TorEngine engine;
            volatile ScheduledFuture<?> timer;
            long readyAt;
            boolean stable;
            boolean retrying;
            boolean recorded;

            TorAttempt(RecoveryPlan plan, BridgeProfile profile) {
                this.plan = plan;
                engine = new TorEngine(RouteVpn.this, profile,
                        (text, ready) -> TOR_WORK.execute(() -> progress(text, ready)),
                        () -> TOR_WORK.execute(() -> failed(false)));
            }

            boolean current() {
                return !closed && !nativeDead && networkUp && revision == networkRevision
                        && torAttempt == this && tor == engine;
            }

            void cancelTimer() {
                ScheduledFuture<?> pending = timer;
                if (pending != null) pending.cancel(false);
                timer = null;
            }

            void armDeadline() {
                if (!current() || timer != null) return;
                timer = TOR_WORK.schedule(() -> {
                    if (!current()) return;
                    timer = null;
                    if (!engine.networkReady()) failed(true);
                }, plan.deadlineSeconds(), TimeUnit.SECONDS);
            }

            void progress(String text, boolean ready) {
                if (!current()) return;
                if (ready && engine.networkReady()) {
                    cancelTimer();
                    retrying = false;
                    if (readyAt == 0) readyAt = SystemClock.elapsedRealtime();
                    if (survey == null && (scopes.values().stream().anyMatch(s -> s.mode == Rules.ALL && s.country == null)
                            || domains.stream().anyMatch(d -> !d.endsWith(".onion") && exitCountries.forSite(d) == null))) {
                        measureExitLatency();
                    }
                    if (!recorded && plan.selected.mode == BridgeProfile.CUSTOM) {
                        recorded = true;
                        rules.recordBridgeSuccess(plan.attempted());
                    }
                } else {
                    if (retrying || ready) return;
                    if (readyAt != 0 && SystemClock.elapsedRealtime() - readyAt >= 60_000) stable = true;
                    readyAt = 0;
                    armDeadline();
                }
                status(text);
            }

            void failed(boolean stalled) {
                if (!current() || retrying || engine.networkReady()) return;
                cancelTimer();
                retrying = true;
                if (readyAt != 0 && SystemClock.elapsedRealtime() - readyAt >= 60_000) stable = true;
                int delay = plan.retrySeconds(stalled, stable);
                Diagnostics.event("Tor", stalled ? "Истекло время построения цепочки" : "Запуск или работа Tor прерваны");
                if (delay > 0) status("Повтор Tor через " + delay + " с");
                timer = TOR_WORK.schedule(() -> {
                    if (!current() || torQueued.get() || networkChanging || engine.networkReady()) return;
                    if (!plan.unchanged(rules.bridgeSettings())) {
                        queueTor(true);
                        return;
                    }
                    RecoveryPlan next = plan.retry(stable);
                    if (next.profile != plan.profile) {
                        Diagnostics.event("Tor", next.profile == Rules.BACKUP_BRIDGES
                                ? "Переход на запасные мосты" : "Возврат на основные мосты");
                    }
                    try {
                        startTor(next);
                    } catch (IllegalArgumentException e) {
                        status("Проверь строки мостов в настройках");
                    }
                }, delay, TimeUnit.SECONDS);
            }
        }

        private void startTor(RecoveryPlan plan) {
            BridgeProfile profile = plan.bridge();
            TorAttempt attempt = new TorAttempt(plan, profile);
            TorEngine previous;
            synchronized (this) {
                if (closed || nativeDead || !networkUp || attempt.revision != networkRevision) return;
                previous = tor;
                cancelRecovery();
                torAttempt = attempt;
                tor = attempt.engine;
                resetCountryEngines(profile);
            }
            synchronized (rotationLock) {
                if (!closed) Traffic.clearTorHistory();
            }
            try {
                if (previous != null) {
                    previous.close();
                    previous.awaitExit();
                }
                if (!attempt.current()) return;
                status("Tor · " + profile.label + " · 0%");
                attempt.engine.start();
                attempt.armDeadline();
            } catch (IOException | RuntimeException e) {
                Diagnostics.failure("Tor", "Ошибка запуска клиента", e);
                attempt.failed(false);
            }
        }

        private synchronized void resetCountryEngines(BridgeProfile profile) {
            if (survey != null) survey.close();
            survey = null;
            countryProfile = profile;
            countryRevision++;
            for (CountryEngine slot : new ArrayList<>(countryEngines.values())) retireCountry(slot, false);
            countryRetryAfter.clear();
        }

        private synchronized CountryEngine acquireCountry(String country) throws IOException {
            if (closed || nativeDead || !networkUp || networkChanging || torQueued.get() || countryProfile == null) {
                throw new IOException("Country router is unavailable");
            }
            CountryEngine slot = countryEngines.get(country);
            if (slot == null) {
                if (SystemClock.elapsedRealtime() < countryRetryAfter.getOrDefault(country, 0L)) {
                    throw new IOException("Country router is waiting to retry");
                }
                if (countryEngines.size() >= MAX_COUNTRY_ENGINES) {
                    CountryEngine idle = null;
                    for (CountryEngine candidate : countryEngines.values()) {
                        if (candidate.users == 0) {
                            idle = candidate;
                            break;
                        }
                    }
                    if (idle == null) throw new IOException("All country routers are in use");
                    retireCountry(idle, false);
                }
                slot = new CountryEngine(country, countryProfile);
                countryEngines.put(country, slot);
                CountryEngine fresh = slot;
                TOR_WORK.execute(() -> startCountry(fresh));
            }
            if (slot.idle != null) {
                slot.idle.cancel(false);
                slot.idle = null;
            }
            slot.users++;
            return slot;
        }

        private void startCountry(CountryEngine slot) {
            if (slot.retired) return;
            try {
                slot.engine.start();
                synchronized (this) {
                    if (!slot.retired) {
                        slot.bootstrapTimeout = TOR_WORK.schedule(() -> {
                            if (!slot.engine.networkReady()) retireCountry(slot, true);
                        }, countryProfile != null && !countryProfile.lines.isEmpty() ? 150 : 90, TimeUnit.SECONDS);
                    }
                }
            } catch (IOException | RuntimeException e) {
                if (!slot.retired) Diagnostics.failure("Tor", "Не запустился выход для " + slot.country, e);
                retireCountry(slot, true);
            }
        }

        private synchronized void releaseCountry(CountryEngine slot) {
            if (--slot.users == 0 && !slot.retired) {
                slot.idle = TOR_WORK.schedule(() -> {
                    synchronized (this) {
                        if (slot.users == 0) retireCountry(slot, false);
                    }
                }, 3, TimeUnit.MINUTES);
            }
        }

        private synchronized void retireCountry(CountryEngine slot, boolean retryDelay) {
            if (slot.retired) return;
            slot.retired = true;
            countryEngines.remove(slot.country);
            if (retryDelay) countryRetryAfter.put(slot.country, SystemClock.elapsedRealtime() + 15_000);
            if (slot.idle != null) slot.idle.cancel(false);
            if (slot.bootstrapTimeout != null) slot.bootstrapTimeout.cancel(false);
            slot.engine.close();
            // Wait on the same executor that starts engines before reusing the country's socket paths.
            TOR_WORK.execute(() -> {
                try {
                    slot.engine.awaitExit();
                } catch (IOException e) {
                    Log.w("TorRoutes", "Country Tor did not stop normally", e);
                }
            });
        }

        private void passTun() throws IOException {
            for (int attempt = 0; attempt < 120 && !closed; attempt++) {
                try (LocalSocket socket = new LocalSocket()) {
                    socket.connect(new LocalSocketAddress(setup.getAbsolutePath(), LocalSocketAddress.Namespace.FILESYSTEM));
                    synchronized (this) {
                        if (closed) return;
                        socket.setFileDescriptorsForSend(new FileDescriptor[]{tun.getFileDescriptor()});
                        socket.getOutputStream().write(1);
                    }
                    return;
                } catch (IOException e) {
                    if (!nativeProcess.isAlive()) throw new IOException("TUN worker exited", e);
                    SystemClock.sleep(45);
                }
            }
            if (!closed) throw new IOException("TUN worker not available");
        }

        private void watchNative() {
            try (BufferedReader lines = new BufferedReader(new InputStreamReader(nativeProcess.getInputStream()))) {
                for (String line; !closed && (line = lines.readLine()) != null;) {
                    if ("READY".equals(line)) {
                        packetStarted.countDown();
                        Diagnostics.event("VPN", "Перехват пакетов запущен");
                    } else {
                        Diagnostics.event("VPN", "Предупреждение обработчика пакетов");
                    }
                }
            } catch (IOException e) {
                if (!closed) Diagnostics.failure("VPN", "Ошибка обработчика пакетов", e);
            }
            if (!closed) {
                nativeDead = true;
                packetStarted.countDown();
                status("Перехват трафика остановился · перезапусти VPN");
            }
        }

        private void accept() {
            LocalServerSocket listening = server;
            while (!closed) {
                try {
                    LocalSocket client = listening.accept();
                    try {
                        if (client.getPeerCredentials().getUid() != android.os.Process.myUid() || !register(client)) {
                            client.close();
                            continue;
                        }
                        workers.execute(() -> route(client));
                    } catch (IOException | RejectedExecutionException e) {
                        release(client);
                    }
                } catch (IOException e) {
                    return;
                }
            }
        }

        private void route(LocalSocket client) {
            String route = "VPN";
            try {
                client.setSoTimeout(3500);
                String[] fields = TorEngine.readLine(client.getInputStream(), 540).split("\t", -1);
                if (fields.length != 5) return;
                InetAddress source = InetAddresses.parseNumericAddress(fields[0]);
                InetAddress destination = InetAddresses.parseNumericAddress(fields[2]);
                int sourcePort = Integer.parseInt(fields[1]);
                int port = Integer.parseInt(fields[3]);
                if (port < 1 || port > 65535) return;
                String host = fields[4];
                if (!host.isEmpty() && (host.length() > 253 || !host.matches("[a-z0-9.-]+"))) return;
                Scope scope = connectionScope(source, sourcePort, destination, port);
                String name = host.isEmpty() ? fields[2] : host;
                String site = Rules.matchingDomain(domains, host);
                boolean useTor = routing.useTor(scope.mode, host, site, scope == unknown);
                route = useTor ? "Tor" : "Напрямую";
                client.setSoTimeout(0);
                if (!scope.streams.tryAcquire()) {
                    Diagnostics.event(route, "Достигнут лимит TCP-соединений");
                    return;
                }
                try {
                    if (useTor) {
                        throughTor(client, scope, site, name, fields[2], host, port);
                    } else {
                        direct(client, scope, name, port);
                    }
                } finally {
                    scope.streams.release();
                }
            } catch (IOException | RuntimeException e) {
                if (!closed) Diagnostics.failure(route, "Сбой TCP-соединения", e);
            } finally {
                release(client);
            }
        }

        private Scope connectionScope(InetAddress source, int sourcePort, InetAddress dest, int port) {
            try {
                int uid = networkManager.getConnectionOwnerUid(android.system.OsConstants.IPPROTO_TCP,
                        new InetSocketAddress(source, sourcePort), new InetSocketAddress(dest, port));
                return scopes.getOrDefault(uid, unknown);
            } catch (RuntimeException e) {
                return unknown;
            }
        }

        boolean hasActiveRule(String key, boolean app) {
            if (!app) return domains.contains(key);
            for (Scope scope : scopes.values()) {
                if (Rules.ownsApp(scope.key, key)) return true;
            }
            return false;
        }

        void rotate(String selected, boolean app) {
            if (externalTor != null || !hasActiveRule(selected, app)) return;

            ArrayList<TorFlow> affected = new ArrayList<>();
            synchronized (rotationLock) {
                if (closed) return;
                String previous = Traffic.rotate(
                        entry -> matchesRoute(selected, app, entry.owner, entry.host),
                        latency -> matchesRoute(selected, app, latency.owner, latency.host));
                Rotation rotation = new Rotation(++rotationCount, previous);
                (app ? appRotations : siteRotations).put(selected, rotation);
                for (TorFlow flow : torFlows) {
                    if (matchesRoute(selected, app, flow.scope.key, flow.name)) {
                        affected.add(flow);
                    }
                }
            }
            if (!affected.isEmpty()) {
                try {
                    workers.execute(() -> affected.forEach(TorFlow::cancel));
                } catch (RejectedExecutionException ignored) {
                    // Session shutdown already closes the active streams.
                }
            }
        }

        private boolean matchesRoute(String selected, boolean app, String owner, String host) {
            return app ? Rules.ownsApp(owner, selected) : selected.equals(Rules.matchingDomain(domains, host));
        }

        private Rotation currentRotation(Scope scope, String name) {
            Rotation latest = null;
            for (String packageName : scope.key.split("[+]")) {
                Rotation candidate = appRotations.get(packageName);
                if (candidate != null && (latest == null || latest.number < candidate.number)) latest = candidate;
            }
            Rotation site = siteRotations.get(Rules.matchingDomain(domains, name));
            if (site != null && (latest == null || latest.number < site.number)) latest = site;
            return latest;
        }

        private void record(Scope scope, String name, boolean viaTor, String country,
                            String exitIp, String message, RouteProblem problem) {
            if (Traffic.privateMode || closed) return;
            String site = !viaTor && routing.directSites.contains(name) ? name : Rules.matchingDomain(domains, name);
            RouteReason why = RouteReason.from(viaTor, scope == unknown, scope.mode, name, site,
                    scope.country, exitCountries.forSite(site));
            Traffic.put(new Traffic.Entry(scope.key, scope.label, name, viaTor, country, exitIp, message, problem, why));
        }

        private void problem(Scope scope, String name, RouteProblem reason) {
            if (closed || networkChanging) return;
            record(scope, name, true, null, null, null, reason);
        }

        private TorEngine.RouteReport reportFor(TorFlow flow, Rotation rotation, TorEngine engine) {
            Scope scope = flow.scope;
            String name = flow.name;
            return (country, exitIp, message) -> {
                synchronized (rotationLock) {
                    if (!closed && !networkChanging && !flow.failedOpening && tor == engine && currentRotation(scope, name) == rotation) {
                        record(scope, name, true, country, exitIp, message, null);
                    }
                }
            };
        }

        private void throughTor(LocalSocket client, Scope scope, String site, String name,
                                String ip, String host, int port)
                throws IOException {
            if (!networkUp || networkChanging) {
                Diagnostics.event("Tor", "TCP закрыт во время смены сети");
                return;
            }
            if (!host.endsWith(".onion")) {
                String country = exitCountries.forSite(site);
                if (host.isEmpty() && hasSiteCountry) {
                    reportUncertainCountry(scope, name, "Домен неизвестен · правило страны не проверено");
                    return;
                }
                if (country == null && (scope == unknown && hasAppCountry || CONFLICTING_COUNTRIES.equals(scope.country))) {
                    reportUncertainCountry(scope, name, "Не удалось однозначно определить страну для приложения");
                    return;
                }
                if (country == null) country = scope.country;
                if (country != null) {
                    throughCountryTor(client, scope, name, ip, host, port, country);
                    return;
                }
                ExitLatency.Survey active = survey;
                String fastest = active == null ? null : active.fastest();
                if (fastest != null && prepareAutomaticExit(active)) {
                    try {
                        throughCountryTor(client, scope, name, ip, host, port, fastest);
                        return;
                    } catch (IOException unavailable) {
                        // Only pre-bridge failures reach here. Never retry a fixed country or replay data.
                        if (closed || networkChanging || survey != active) throw unavailable;
                        active.close();
                        Diagnostics.event("Tor", "Быстрый выход недоступен, возвращаемся к обычному выбору Tor");
                    }
                }
            }
            ExternalTor proxy = externalTor;
            if (proxy != null) {
                throughExternalTor(proxy, client, scope, site, name, ip, host, port);
                return;
            }
            TorEngine engine = tor;
            TorFlow flow = new TorFlow(scope, name, client);
            String key = scope.key + "|" + name;
            Rotation rotation;
            ExitChoice choice;
            synchronized (rotationLock) {
                if (closed || !networkUp || networkChanging || tor != engine) return;
                rotation = currentRotation(scope, name);
                choice = rotation == null ? null : rotation.choices.computeIfAbsent(key, k -> new ExitChoice());
                torFlows.add(flow);
            }
            TorEngine.RouteReport report = reportFor(flow, rotation, engine);
            boolean opened = false;
            try {
                if (engine == null || !engine.running()) {
                    problem(scope, name, RouteProblem.PENDING);
                    Diagnostics.event("Tor", "TCP ожидает запуска Tor");
                    return;
                }
                if (!scope.openingTor.tryAcquire()) {
                    problem(scope, name, RouteProblem.BUSY);
                    return;
                }
                LocalSocket remote;
                try {
                    String pending = rotation == null ? "Ожидаем выходной узел" : "Подбираем новый выход";
                    report.show(null, null, engine.networkReady() ? pending : "Tor подключается");
                    String circuit = scope == unknown || host.isEmpty() || name.endsWith(".onion") ? name : site;
                    String isolation = token(scope.key + "|" + (circuit == null ? "" : circuit));
                    long started = SystemClock.elapsedRealtime();
                    remote = openTorFlow(engine, flow, report, key, isolation, ip, host, port, rotation, choice);
                    synchronized (rotationLock) {
                        if (!closed && !networkChanging && tor == engine && currentRotation(scope, name) == rotation) {
                            Traffic.measure(scope.key, name, SystemClock.elapsedRealtime() - started);
                        }
                    }
                } finally {
                    scope.openingTor.release();
                }
                opened = true;
                Diagnostics.event("Tor", "TCP-соединение через встроенный Tor открыто");
                bridge(scope, client, remote, remote.getInputStream(), remote.getOutputStream(), remote::shutdownOutput);
            } catch (IOException e) {
                if (opened) {
                    if (!closed) Diagnostics.failure("Tor", "Передача завершилась после открытия TCP", e);
                    return;
                }
                synchronized (rotationLock) {
                    flow.failedOpening = true;
                    if (engine != null && tor == engine && currentRotation(scope, name) == rotation) {
                        problem(scope, name, engine.networkReady() ? RouteProblem.opening(e) : RouteProblem.PENDING);
                    }
                }
                throw e;
            } finally {
                synchronized (rotationLock) {
                    torFlows.remove(flow);
                }
                flow.discardRemote();
            }
        }

        private void reportUncertainCountry(Scope scope, String name, String message) {
            record(scope, name, true, null, null, message, null);
            Diagnostics.event("Tor", message);
        }

        private void throughCountryTor(LocalSocket client, Scope scope, String name, String ip,
                                       String host, int port, String country) throws IOException {
            TorFlow flow = new TorFlow(scope, name, client);
            final long revision = countryRevision;
            final Rotation rotation;
            synchronized (rotationLock) {
                if (closed || networkChanging) return;
                rotation = currentRotation(scope, name);
                torFlows.add(flow);
            }
            TorEngine.RouteReport report = (code, exitIp, message) -> {
                synchronized (rotationLock) {
                    if (!closed && !networkChanging && !flow.failedOpening && countryRevision == revision
                            && currentRotation(scope, name) == rotation) {
                        record(scope, name, true, code, exitIp, message, null);
                    }
                }
            };
            CountryEngine slot = null;
            boolean opened = false;
            try {
                if (externalTor != null) {
                    report.show(null, null, "Выбор страны доступен во встроенном Tor");
                    return;
                }
                if (!scope.openingTor.tryAcquire()) {
                    problem(scope, name, RouteProblem.BUSY);
                    return;
                }
                LocalSocket remote;
                try {
                    if (!openingCountry.tryAcquire()) {
                        problem(scope, name, RouteProblem.BUSY);
                        return;
                    }
                    try {
                        slot = acquireCountry(country);
                        long started = SystemClock.elapsedRealtime();
                        if (!slot.engine.networkReady()) {
                            report.show(null, null, "Выход " + country + " · строим цепочку");
                            while (!slot.engine.networkReady()) {
                                flow.check();
                                if (slot.retired || countryRevision != revision) throw new EOFException("Country router changed");
                                if (SystemClock.elapsedRealtime() - started >= COUNTRY_OPEN_TIMEOUT_MS) {
                                    throw new SocketTimeoutException("Waiting for the country router to bootstrap");
                                }
                                SystemClock.sleep(200);
                            }
                        }
                        String route = scope.key + "|country|" + country + "|" + name;
                        String isolation = token(rotation == null ? route : route + "|rotation|" + rotation.number);
                        TorEngine.Target target = new TorEngine.Target(name, report, false);
                        remote = slot.engine.connectCountryTarget(target, isolation, ip, host, port,
                                COUNTRY_OPEN_TIMEOUT_MS, flow);
                        if (slot.retired || countryRevision != revision) throw new EOFException("Country router changed");
                        flow.check();
                        synchronized (rotationLock) {
                            if (!closed && !networkChanging && countryRevision == revision
                                    && currentRotation(scope, name) == rotation) {
                                Traffic.measure(scope.key, name, SystemClock.elapsedRealtime() - started);
                            }
                        }
                    } finally {
                        openingCountry.release();
                    }
                } finally {
                    scope.openingTor.release();
                }
                opened = true;
                Diagnostics.event("Tor", "Подтверждён TCP-выход в стране " + country);
                bridge(scope, client, remote, remote.getInputStream(), remote.getOutputStream(), remote::shutdownOutput);
            } catch (IOException e) {
                if (opened) {
                    if (!closed) Diagnostics.failure("Tor", "Передача завершилась после открытия TCP", e);
                    return;
                }
                synchronized (rotationLock) {
                    flow.failedOpening = true;
                    if (countryRevision == revision && currentRotation(scope, name) == rotation) {
                        RouteProblem issue = RouteProblem.opening(e);
                        problem(scope, name, slot == null || slot.retired || !slot.engine.networkReady()
                                ? RouteProblem.COUNTRY : issue);
                    }
                }
                throw e;
            } finally {
                synchronized (rotationLock) {
                    torFlows.remove(flow);
                }
                flow.discardRemote();
                if (slot != null) releaseCountry(slot);
            }
        }

        private void throughExternalTor(ExternalTor proxy, LocalSocket client, Scope scope, String site,
                                        String name, String ip, String host, int port) throws IOException {
            if (!proxy.verified) {
                Diagnostics.event("Orbot", "TCP закрыт до проверки подключения Orbot");
                if (isCurrent(proxy)) problem(scope, name, RouteProblem.ORBOT);
                return;
            }
            if (!scope.openingTor.tryAcquire()) {
                problem(scope, name, RouteProblem.BUSY);
                return;
            }
            Socket remote;
            try {
                long started = SystemClock.elapsedRealtime();
                String circuit = scope == unknown || host.isEmpty() || name.endsWith(".onion") ? name : site;
                String isolation = token(scope.key + "|" + (circuit == null ? "" : circuit));
                remote = proxy.open(isolation, ip, host, port, 25_000);
                synchronized (rotationLock) {
                    if (!networkChanging && isCurrent(proxy)) {
                        Traffic.measure(scope.key, name, SystemClock.elapsedRealtime() - started);
                    record(scope, name, true, null, null, "Через Orbot", null);
                    }
                }
            } catch (ExternalTor.ProxyUnavailable e) {
                if (isCurrent(proxy)) problem(scope, name, RouteProblem.ORBOT);
                if (proxy.invalidate() && isCurrent(proxy)) verifyExternalTor(proxy);
                throw e;
            } catch (IOException e) {
                if (isCurrent(proxy)) problem(scope, name, RouteProblem.opening(e));
                throw e;
            } finally {
                scope.openingTor.release();
            }
            try {
                Diagnostics.event("Orbot", "TCP-соединение через Orbot открыто");
                bridge(scope, client, remote, remote.getInputStream(), remote.getOutputStream(), remote::shutdownOutput);
            } finally {
                proxy.release(remote);
            }
        }

        private LocalSocket openTorFlow(TorEngine engine, TorFlow flow, TorEngine.RouteReport report,
                                        String key, String defaultIsolation, String ip, String host,
                                        int port, Rotation rotation, ExitChoice choice) throws IOException {
            if (rotation == null) {
                int timeout = engine.networkReady() ? 25_000 : 45_000;
                TorEngine.Target target = new TorEngine.Target(flow.name, report, true);
                try {
                    return engine.connectTarget(target, defaultIsolation, ip, host, port, timeout, flow);
                } catch (IOException e) {
                    boolean retryable = e instanceof EOFException || e instanceof SocketTimeoutException
                            || e instanceof TorEngine.SocksFailure && ((TorEngine.SocksFailure) e).retryable();
                    if (!retryable || closed || tor != engine || !networkUp || !engine.networkReady()) throw e;
                    flow.check();
                    return engine.connectTarget(target, defaultIsolation, ip, host, port, 12_000, flow);
                }
            }
            String prefix = key + "|rotation|" + rotation.number + "|";
            if (!choice.selecting.compareAndSet(false, true)) {
                return engine.connectTarget(new TorEngine.Target(flow.name, report, true), choice.awaitToken(),
                        ip, host, port, 25_000, flow);
            }
            if (rotation.previousCountry == null || flow.name.endsWith(".onion")) {
                String isolation = token(prefix + 0);
                choice.token.complete(isolation);
                return engine.connectTarget(new TorEngine.Target(flow.name, report, true), isolation,
                        ip, host, port, 25_000, flow);
            }
            return chooseDifferentExit(engine, flow, report, prefix, ip, host, port, rotation.previousCountry, choice);
        }

        private LocalSocket chooseDifferentExit(TorEngine engine, TorFlow flow, TorEngine.RouteReport report,
                                                 String prefix, String ip, String host, int port,
                                                 String previousCountry, ExitChoice choice) throws IOException {
            String isolation = token(prefix + 0);
            try {
                for (int attempt = 0; attempt < 3; attempt++) {
                    isolation = token(prefix + attempt);
                    TorEngine.Target target = new TorEngine.Target(flow.name, report, false);
                    LocalSocket candidate;
                    try {
                        candidate = engine.connectTarget(target, isolation, ip, host, port, 14_000, flow);
                    } catch (IOException e) {
                        flow.check();
                        if (attempt == 2 || closed || tor != engine) throw e;
                        continue;
                    }
                    String country = target.awaitCountry();
                    if (country == null || !previousCountry.equals(country) || attempt == 2) {
                        target.accept();
                        return candidate;
                    }
                    flow.discardRemote();
                }
                throw new IOException("Tor exit selection incomplete");
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new IOException("Tor route selection interrupted", e);
            } finally {
                choice.token.complete(isolation);
            }
        }

        private String token(String key) {
            try {
                byte[] hash = MessageDigest.getInstance("SHA-256").digest((tokenSalt + key).getBytes(StandardCharsets.US_ASCII));
                char[] hex = "0123456789abcdef".toCharArray();
                StringBuilder value = new StringBuilder(32);
                for (int i = 0; i < 16; i++) {
                    value.append(hex[(hash[i] & 255) >> 4]).append(hex[hash[i] & 15]);
                }
                return value.toString();
            } catch (NoSuchAlgorithmException e) {
                throw new AssertionError(e);
            }
        }

        private void direct(LocalSocket client, Scope scope, String host, int port) throws IOException {
            Network network;
            long revision;
            synchronized (this) {
                if (!networkUp || closed) return;
                revision = networkRevision;
                network = networkCallbackRegistered ? underlying : networkManager.getActiveNetwork();
            }
            if (network != null) {
                NetworkCapabilities caps = networkManager.getNetworkCapabilities(network);
                if (caps == null || caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)) network = null;
            }
            InetAddress[] addresses = network == null ? InetAddress.getAllByName(host) : network.getAllByName(host);
            IOException last = new IOException("No direct address");
            for (InetAddress address : addresses) {
                Socket remote = new Socket();
                synchronized (this) {
                    if (revision != networkRevision || !register(remote)) {
                        remote.close();
                        return;
                    }
                }
                boolean connected = false;
                try {
                    remote.getReuseAddress(); // Initialize the socket descriptor before protect().
                    if (!protect(remote)) throw new IOException("Socket protection failed");
                    if (network != null) network.bindSocket(remote);
                    remote.connect(new InetSocketAddress(address, port), 3500);
                    connected = true;
                    Diagnostics.event("Напрямую", "TCP-соединение открыто");
                    synchronized (this) {
                        if (closed || revision != networkRevision) return;
                        record(scope, host, false, null, null, null, null);
                    }
                    bridge(scope, client, remote, remote.getInputStream(), remote.getOutputStream(), remote::shutdownOutput);
                    return;
                } catch (IOException e) {
                    if (connected) throw e;
                    last = e;
                } finally {
                    release(remote);
                }
            }
            throw last;
        }

        private void bridge(Scope scope, LocalSocket client, Closeable remote, InputStream fromRemote, OutputStream toRemote,
                            Shutdown shutdown) throws IOException {
            OutputStream toClient = client.getOutputStream();
            toClient.write(1);
            workers.execute(() -> {
                try {
                    usage.transfer(client.getInputStream(), toRemote, scope.key, scope.label, true);
                    shutdown.run();
                } catch (IOException e) {
                    TorEngine.closeQuietly(remote);
                }
            });
            usage.transfer(fromRemote, toClient, scope.key, scope.label, false);
            client.shutdownOutput();
        }

        private final AtomicBoolean checkingConnection = new AtomicBoolean();

        private CompletableFuture<ConnectionCheck.Result> checkConnection(Consumer<ConnectionCheck.Stage> onStage) {
            CompletableFuture<ConnectionCheck.Result> result = new CompletableFuture<>();
            if (!checkingConnection.compareAndSet(false, true)) {
                result.complete(connectionCheckResult("идёт проверка", "повтори после её завершения"));
                return result;
            }
            try {
                workers.execute(() -> {
                    try {
                        result.complete(probeConnection(onStage));
                    } catch (RuntimeException e) {
                        Diagnostics.failure("Проверка", "Ошибка проверки VPN", e);
                        result.complete(connectionCheckResult("проверка прервана", "попробуй ещё раз"));
                    } finally {
                        checkingConnection.set(false);
                    }
                });
            } catch (RejectedExecutionException e) {
                checkingConnection.set(false);
                result.complete(new ConnectionCheck.Result("выключен", "ожидает VPN", "пропущен"));
            }
            return result;
        }

        private <T> T fetchRelease(String host, TorCheck.Request<T> request) throws IOException {
            long revision = networkRevision;
            TorEngine engine = tor;
            ExternalTor proxy = externalTor;
            if (!isCheckCurrent(revision, engine, proxy) || torQueued.get()) throw new IOException("Connection changed");
            String isolation = token("veil-releases");
            T result;
            if (proxy != null) {
                Socket socket = proxy.open(isolation, "", host, 443, 12_000);
                try { result = request.run(socket); }
                finally { proxy.release(socket); }
            } else {
                if (engine == null || !engine.networkReady()) throw new IOException("Tor not ready");
                TorEngine.Target target = new TorEngine.Target(host, (a, b, c) -> {}, false);
                LocalSocket upstream = engine.connectTarget(target, isolation, "", host, 443,
                        12_000, s -> { if (closed) throw new IOException("Session closed"); });
                try {
                    if (!register(upstream)) throw new IOException("Session closed");
                    result = TorCheck.withSocket(upstream, workers, request);
                } finally { release(upstream); }
            }
            if (!isCheckCurrent(revision, engine, proxy)) throw new IOException("Connection changed");
            return result;
        }

        private ConnectionCheck.Result probeConnection(Consumer<ConnectionCheck.Stage> onStage) {
            if (closed || !captureReady || nativeDead) {
                return connectionCheckResult("ожидает перехвата трафика", "пропущен");
            }
            onStage.accept(ConnectionCheck.Stage.TOR);
            long revision;
            synchronized (this) {
                if (!networkUp) return connectionCheckResult("ожидает сеть", "пропущен");
                if (networkChanging) return connectionCheckResult("восстанавливается после смены сети", "пропущен");
                revision = networkRevision;
            }
            TorEngine engine = tor;
            ExternalTor proxy = externalTor;
            String torState = proxy == null ? "цепочка готова" : "проверяем Orbot";
            if (torQueued.get() || (proxy == null && (engine == null || !engine.networkReady()))) {
                return connectionCheckResult(Traffic.status, "цепочка ещё не готова");
            }
            try {
                onStage.accept(ConnectionCheck.Stage.REQUEST);
                String isolation = token("connection-check");
                if (proxy != null) {
                    proxy.verify(isolation);
                } else {
                    TorEngine.Target target = new TorEngine.Target(TorCheck.HOST, (country, ip, message) -> {}, false);
                    LocalSocket upstream = engine.connectTarget(target, isolation, "", TorCheck.HOST, 443, 10_000,
                            socket -> { if (closed) throw new IOException("VPN session closed"); });
                    try {
                        if (!register(upstream)) throw new IOException("VPN session closed");
                        TorCheck.requireTorExit(upstream, workers);
                    } finally {
                        release(upstream);
                    }
                }
                if (!isCheckCurrent(revision, engine, proxy)) {
                    return connectionCheckResult("состояние изменилось", "повтори проверку");
                }
                Diagnostics.event("Проверка", "Tor Project подтвердил выход через Tor");
                return new ConnectionCheck.Result("включён", proxy == null ? torState : "Orbot подключён", "Tor Project подтвердил выход");
            } catch (IOException e) {
                if (!isCheckCurrent(revision, engine, proxy)) {
                    return connectionCheckResult("состояние изменилось", "повтори проверку");
                }
                Diagnostics.failure("Проверка", "Tor Project не подтвердил выход", e);
                String reason = e instanceof SocketTimeoutException ? "истекло время ожидания" : "Tor-выход не подтверждён";
                return connectionCheckResult(torState, reason);
            }
        }

        private ConnectionCheck.Result connectionCheckResult(String torState, String requestState) {
            String vpnState = closed || active != this ? "выключен"
                    : captureReady && !nativeDead ? "включён" : Traffic.status;
            return new ConnectionCheck.Result(vpnState, torState, requestState);
        }

        private synchronized boolean isCheckCurrent(long revision, TorEngine engine, ExternalTor proxy) {
            return !closed && !nativeDead && !networkChanging && networkUp && networkRevision == revision
                    && tor == engine && externalTor == proxy;
        }

        private synchronized boolean register(Closeable socket) {
            return !closed && pipes.add(socket);
        }

        private void release(Closeable socket) {
            pipes.remove(socket);
            TorEngine.closeQuietly(socket);
        }

        private void fail(String text) {
            main.post(() -> {
                if (active == this) stopRoutes(text);
                else if (replacement == this) {
                    replacement = null;
                    close();
                    Toast.makeText(AppLanguage.wrap(RouteVpn.this), R.string.apply_failed, Toast.LENGTH_LONG).show();
                }
            });
        }

        private void status(String text) {
            torMessage = text;
            publishStatus();
        }

        private void publishStatus() {
            main.post(() -> {
                if (active != this || closed) return;
                String text = nativeDead ? "Перехват трафика остановился · перезапусти VPN" : torMessage;
                if (!nativeDead && !networkUp) text = "Ожидаем Wi-Fi или мобильную сеть…";
                else if (!nativeDead && networkChanging) text = "Смена сети · восстанавливаем Tor…";
                Traffic.canReconnect = captureReady && !nativeDead && networkUp && !networkChanging && !torQueued.get();
                boolean changed = !Traffic.status.equals(text);
                Traffic.updateVpn(true, captureReady && !nativeDead, text);
                if (changed) {
                    getSystemService(NotificationManager.class).notify(NOTICE, notification(text));
                }
            });
        }

        @Override public synchronized void close() {
            closed = true;
            cancelRecovery();
            packetStarted.countDown();
            resetCountryEngines(null);
            main.removeCallbacks(checkPhysicalNetwork);
            main.removeCallbacks(pollForegroundNotice);
            if (networkRecovery != null) networkRecovery.cancel(false);
            closeExternalTor();
            if (nativeProcess != null) nativeProcess.destroy();
            if (networkCallbackRegistered) {
                try {
                    networkManager.unregisterNetworkCallback(networkChanges);
                } catch (RuntimeException e) {
                    Log.d("TorRoutes", "Default network observer already gone", e);
                }
            }
            TorEngine engine = tor;
            if (engine != null) {
                engine.close();
                TOR_WORK.execute(() -> {
                    try {
                        engine.awaitExit();
                    } catch (IOException e) {
                        Log.w("TorRoutes", "Tor did not stop normally", e);
                    }
                });
            }
            if (server != null) {
                try { server.close(); } catch (IOException ignored) {}
            }
            ArrayList<TorFlow> openFlows;
            synchronized (rotationLock) {
                openFlows = new ArrayList<>(torFlows);
            }
            openFlows.forEach(TorFlow::cancel);
            for (Closeable socket : new ArrayList<>(pipes)) release(socket);
            TorEngine.closeQuietly(tun);
            workers.shutdownNow();
            setup.delete();
        }
    }

}
