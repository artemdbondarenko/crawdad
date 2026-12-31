package io.github.artemdbondarenko.crawdad.service;

import io.github.artemdbondarenko.crawdad.adapter.AgentAdapter;
import io.github.artemdbondarenko.crawdad.adapter.Mode;
import io.github.artemdbondarenko.crawdad.adapter.RepositoryConfigurationException;
import io.github.artemdbondarenko.crawdad.protocol.ErrorCode;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustGive;
import io.github.artemdbondarenko.crawdad.protocol.ProtocolMessage.FolderTrustPage;
import io.github.artemdbondarenko.crawdad.service.adapter.FakeAgentAdapter;
import io.github.artemdbondarenko.crawdad.service.adapter.ProtectedPaths;
import io.github.artemdbondarenko.crawdad.service.changes.Changes;
import io.github.artemdbondarenko.crawdad.service.device.ConnectionRegistry;
import io.github.artemdbondarenko.crawdad.service.device.Device;
import io.github.artemdbondarenko.crawdad.service.device.DeviceRegistry;
import io.github.artemdbondarenko.crawdad.service.device.Listener;
import io.github.artemdbondarenko.crawdad.service.log.LogText;
import io.github.artemdbondarenko.crawdad.service.log.WarningAggregator;
import io.github.artemdbondarenko.crawdad.service.mode.ModePolicy;
import io.github.artemdbondarenko.crawdad.service.mode.NewChatMode;
import io.github.artemdbondarenko.crawdad.service.mode.NewChatModeStore;
import io.github.artemdbondarenko.crawdad.service.pairing.PairingCodes;
import io.github.artemdbondarenko.crawdad.service.pairing.PairingHandler;
import io.github.artemdbondarenko.crawdad.service.pairing.PairingHandler.KeyedDevice;
import io.github.artemdbondarenko.crawdad.service.pairing.Site;
import io.github.artemdbondarenko.crawdad.service.pictures.AgentPictureFile;
import io.github.artemdbondarenko.crawdad.service.pictures.PictureStore;
import io.github.artemdbondarenko.crawdad.service.pictures.PicturesHandler;
import io.github.artemdbondarenko.crawdad.service.session.Chats;
import io.github.artemdbondarenko.crawdad.service.session.JsonSessionStore;
import io.github.artemdbondarenko.crawdad.service.session.JsonlTimelineStore;
import io.github.artemdbondarenko.crawdad.service.session.PictureCopies;
import io.github.artemdbondarenko.crawdad.service.session.SessionEntry;
import io.github.artemdbondarenko.crawdad.service.session.SessionRegistry;
import io.github.artemdbondarenko.crawdad.service.session.TimelineStore;
import io.github.artemdbondarenko.crawdad.service.speech.Speech;
import io.github.artemdbondarenko.crawdad.service.speech.SpeechHandler;
import io.github.artemdbondarenko.crawdad.service.storage.DataDirectory;
import io.github.artemdbondarenko.crawdad.service.tls.LocalCa;
import io.github.artemdbondarenko.crawdad.service.tls.LocalCa.ServerCertificate;
import io.github.artemdbondarenko.crawdad.service.tls.LocalCa.UnusableRootException;
import io.github.artemdbondarenko.crawdad.service.tls.TlsMaterial;
import io.github.artemdbondarenko.crawdad.service.tls.TlsMaterial.UnusableFileException;
import io.github.artemdbondarenko.crawdad.service.trust.FolderGate;
import io.github.artemdbondarenko.crawdad.service.trust.FolderTrust;
import io.github.artemdbondarenko.crawdad.service.trust.FolderTrustStore;
import io.github.artemdbondarenko.crawdad.service.ui.UiPackageHandler;
import io.github.artemdbondarenko.crawdad.service.ui.UiPackages.OwnPackage;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.Socket;
import java.net.SocketException;
import java.net.URI;
import java.net.UnknownHostException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedChannelException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.function.BiFunction;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.eclipse.jetty.http.HttpField;
import org.eclipse.jetty.http.HttpHeader;
import org.eclipse.jetty.http.HttpVersion;
import org.eclipse.jetty.http.PreEncodedHttpField;
import org.eclipse.jetty.http.UriCompliance;
import org.eclipse.jetty.io.QuietException;
import org.eclipse.jetty.server.Connector;
import org.eclipse.jetty.server.Handler;
import org.eclipse.jetty.server.HttpConfiguration;
import org.eclipse.jetty.server.HttpConnectionFactory;
import org.eclipse.jetty.server.NetworkConnectionLimit;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.Response;
import org.eclipse.jetty.server.Server;
import org.eclipse.jetty.server.ServerConnector;
import org.eclipse.jetty.server.SslConnectionFactory;
import org.eclipse.jetty.server.handler.ErrorHandler;
import org.eclipse.jetty.server.handler.ResourceHandler;
import org.eclipse.jetty.util.Callback;
import org.eclipse.jetty.util.component.LifeCycle;
import org.eclipse.jetty.util.resource.Resource;
import org.eclipse.jetty.util.resource.ResourceFactory;
import org.eclipse.jetty.util.thread.Scheduler;
import org.eclipse.jetty.util.ssl.SslContextFactory;
import org.eclipse.jetty.websocket.api.Session;
import org.eclipse.jetty.websocket.api.StatusCode;
import org.eclipse.jetty.websocket.server.ServerUpgradeRequest;
import org.eclipse.jetty.websocket.server.ServerUpgradeResponse;
import org.eclipse.jetty.websocket.server.WebSocketUpgradeHandler;

/**
 * The HTTP server of the service. It always serves {@code 127.0.0.1} over plain HTTP; with
 * {@code --host} it also serves that network address, over TLS only. Both serve the files of the web
 * client, exchange a pairing code for a device key and accept the WebSocket of a paired device on
 * {@link #WEBSOCKET_PATH}, each checking {@code Origin} and {@code Host} against its own address.
 * Started with {@link #start}.
 */
public final class CrawdadServer {

    public static final String WEBSOCKET_PATH = "/ws";

    /** The largest text frame a client may send, in bytes; a larger one closes the connection (1009). */
    public static final int MAX_TEXT_MESSAGE_SIZE = 64 * 1024;

    /** Connections the network address serves at once; further ones wait in the queue of the OS. */
    static final int MAX_NETWORK_CONNECTIONS = 32;

    /** A connection to the network address that stays silent this long is closed. */
    static final Duration NETWORK_IDLE_TIMEOUT = Duration.ofSeconds(30);

    private static final Logger LOG = System.getLogger(CrawdadServer.class.getName());

    /**
     * How the service keeps a WebSocket alive: a ping every {@code pingInterval} (MSG-12), and a close once
     * nothing has come from the client — no message, ping or pong — for {@code idleTimeout} (MSG-13).
     */
    record Heartbeat(Duration pingInterval, Duration idleTimeout) {

        /** The intervals of the specification. */
        static final Heartbeat DEFAULT = new Heartbeat(Duration.ofSeconds(30), Duration.ofSeconds(90));

        Heartbeat {
            if (!pingInterval.isPositive() || idleTimeout.compareTo(pingInterval) <= 0) {
                throw new IllegalArgumentException("Pings every " + pingInterval + " cannot keep alive a connection"
                        + " closed after " + idleTimeout);
            }
        }

        /**
         * Jetty's own idle timeout of a WebSocket, only a backstop: the service's pings reset it whether or
         * not the client answers, so the close after {@link #idleTimeout} of silence is the service's own.
         */
        Duration jettyIdleTimeout() {
            return idleTimeout.plus(pingInterval);
        }
    }

    /**
     * The certificate the network address presents, the server certificate first; the name the address
     * is printed with; and, for the service's own root, the SHA-256 fingerprint of that root.
     */
    record NetworkCertificate(PrivateKey privateKey, List<X509Certificate> chain, String addressName,
            Optional<String> rootFingerprint) {

        NetworkCertificate {
            Objects.requireNonNull(privateKey, "privateKey");
            chain = List.copyOf(chain);
            Objects.requireNonNull(addressName, "addressName");
            Objects.requireNonNull(rootFingerprint, "rootFingerprint");
        }

        /** The certificate for {@code config}, with the own root under the data directory of the user. */
        static Optional<NetworkCertificate> forConfig(ServiceConfig config)
                throws IOException, UnusableRootException, UnusableFileException {
            return forConfig(config, () -> LocalCa.forThisMachine(DataDirectory.fromEnvironment()));
        }

        /**
         * None without {@code --host}; the owner's files, named after their certificate, when given;
         * otherwise one issued by {@code ownRoot} for {@code --host} as given. Never falls back from one to the other.
         */
        static Optional<NetworkCertificate> forConfig(ServiceConfig config, Supplier<LocalCa> ownRoot)
                throws IOException, UnusableRootException, UnusableFileException {
            if (config.host().equals(ServiceConfig.DEFAULT_HOST)) {
                return Optional.empty();
            }
            if (config.tls().isPresent()) {
                TlsMaterial files = TlsMaterial.read(config.tls().get());
                return Optional.of(new NetworkCertificate(files.privateKey(), files.chain(), files.addressName(),
                        Optional.empty()));
            }
            ServerCertificate own = ownRoot.get().issue(config.host());
            return Optional.of(new NetworkCertificate(own.privateKey(), own.chain(), config.host(),
                    Optional.of(own.rootFingerprint())));
        }

        /** An in-memory PKCS#12 key store with this one entry, protected by the password. */
        KeyStore keyStore(char[] password) throws GeneralSecurityException, IOException {
            KeyStore store = KeyStore.getInstance("PKCS12");
            store.load(null, null);
            store.setKeyEntry(ServerCertificate.ALIAS, privateKey, password, chain.toArray(Certificate[]::new));
            return store;
        }

        /** Keeps the private key out of logs and error messages. */
        @Override
        public String toString() {
            return "NetworkCertificate[privateKey=<hidden>, subject="
                    + chain.getFirst().getSubjectX500Principal().getName() + ", addressName=" + addressName
                    + ", rootFingerprint=" + rootFingerprint + "]";
        }
    }

    /** The TLS connector of the network address and the name its address is printed with. */
    private record Network(ServerConnector connector, String name, SslContextFactory.Server tls) {}

    private final Server server;
    private final ServerConnector loopback;
    /** Null without {@code --host}. */
    private final Network network;
    private final NewChatMode newChats;
    private final FolderGate folder;
    private final DeviceRegistry devices;
    private final ConnectionRegistry connections;
    private final Chats chats;
    private final Changes changes;
    private final Heartbeat heartbeat;
    private final PairingCodes codes;
    private final WarningAggregator refusals = new WarningAggregator(LOG);

    private CrawdadServer(Server server, ServerConnector loopback, Network network, AgentAdapter adapter,
            NewChatMode newChats, FolderTrust trust, ChatStores stores, Changes changes, DeviceRegistry devices,
            ConnectionRegistry connections, Heartbeat heartbeat, PairingCodes codes) {
        this.server = server;
        this.codes = codes;
        this.loopback = loopback;
        this.network = network;
        this.newChats = newChats;
        this.folder = new FolderGate(trust, devices::isActive, this::trustChanged);
        this.changes = changes;
        changes.trustChanged(folder.trusted());
        this.devices = devices;
        this.connections = connections;
        this.chats = new Chats(adapter, stores.registry(), stores.timelines(), stores.pictures(),
                stores.copies(), newChats, folder, devices.takeBackBefore(), InstantSource.system(),
                task -> Thread.ofVirtual().name("crawdad-chat").start(task));
        chats.whenWorkEnds(changes::workEnded);
        this.heartbeat = heartbeat;
    }

    /** Starts the server with the built-in {@link FakeAgentAdapter} and a throwaway registry. */
    static CrawdadServer start(ServiceConfig config, String staticRoot) throws Exception {
        return start(config, staticRoot, new FakeAgentAdapter());
    }

    /**
     * Starts the server. {@code staticRoot} is a classpath directory with the client files, such as
     * {@code "static/"}; the service refuses to start without it. The chats are answered by
     * {@code adapter}. With {@code --host} the certificate comes from the files in
     * {@code config} or from the service's own root; an unusable one stops the start. Devices pair into
     * a throwaway registry, as with {@link #start(ServiceConfig, String, AgentAdapter, Optional)}.
     */
    static CrawdadServer start(ServiceConfig config, String staticRoot, AgentAdapter adapter)
            throws Exception {
        return start(config, staticRoot, adapter, NetworkCertificate.forConfig(config));
    }

    /**
     * Starts the server with {@code certificate}, a throwaway device registry in a temporary directory,
     * removed when the server stops, and its own connection registry; for tests that do not look at the devices.
     */
    static CrawdadServer start(ServiceConfig config, String staticRoot, AgentAdapter adapter,
            Optional<NetworkCertificate> certificate) throws Exception {
        Path temporary = Files.createTempDirectory("crawdad-");
        try {
            DeviceRegistry devices = DeviceRegistry.open(
                    new DataDirectory(temporary.resolve("data"), temporary.resolve("run")), Clock.systemUTC());
            CrawdadServer started = start(config, staticRoot, adapter, certificate, devices,
                    new ConnectionRegistry(), new PairingCodes());
            started.whenStopped(() -> deleteQuietly(temporary));
            return started;
        } catch (Exception e) {
            deleteQuietly(temporary);
            throw e;
        }
    }

    private static void deleteQuietly(Path directory) {
        try (Stream<Path> paths = Files.walk(directory)) {
            for (Path path : paths.sorted(Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        } catch (IOException e) {
            LOG.log(Level.WARNING, "Could not delete the temporary directory " + LogText.safe(directory.toString()), e);
        }
    }

    /**
     * Starts the server with {@code certificate} for the network address, needed exactly with {@code --host}.
     * Devices pair into {@code devices} with codes from {@code codes}; their open WebSockets are kept in
     * {@code connections}, where revoking a device finds them.
     */
    static CrawdadServer start(ServiceConfig config, String staticRoot, AgentAdapter adapter,
            Optional<NetworkCertificate> certificate, DeviceRegistry devices, ConnectionRegistry connections,
            PairingCodes codes) throws Exception {
        return start(config, staticRoot, adapter, certificate, devices, connections, codes, Heartbeat.DEFAULT);
    }

    /** As {@link #start(ServiceConfig, String, AgentAdapter, Optional, DeviceRegistry, ConnectionRegistry,
     * PairingCodes)}, keeping WebSockets alive with {@code heartbeat}; tests shorten its intervals. */
    static CrawdadServer start(ServiceConfig config, String staticRoot, AgentAdapter adapter,
            Optional<NetworkCertificate> certificate, DeviceRegistry devices, ConnectionRegistry connections,
            PairingCodes codes, Heartbeat heartbeat) throws Exception {
        return startWithThrowawayChats(config, staticRoot, adapter, certificate, devices, connections, codes,
                heartbeat, Optional.empty(), noFreeModes(adapter), trustedFolder());
    }

    /**
     * As {@link #start(ServiceConfig, String, AgentAdapter, Optional, DeviceRegistry, ConnectionRegistry,
     * PairingCodes)}, serving {@code ui}, the owner's UI package, under {@code /ui/} to paired devices and
     * {@code ui/} of {@code staticRoot}, the built-in {@code default}, to everyone else ({@code UIPKG-4}).
     */
    static CrawdadServer start(ServiceConfig config, String staticRoot, AgentAdapter adapter,
            Optional<NetworkCertificate> certificate, DeviceRegistry devices, ConnectionRegistry connections,
            PairingCodes codes, Optional<OwnPackage> ui) throws Exception {
        return startWithThrowawayChats(config, staticRoot, adapter, certificate, devices, connections, codes,
                Heartbeat.DEFAULT, ui, noFreeModes(adapter), trustedFolder());
    }

    /** Where the chats are kept: their registry, their timelines and their pictures. */
    record ChatStores(SessionRegistry registry, TimelineStore timelines, PictureStore pictures,
            PictureCopies copies) {

        static ChatStores in(DataDirectory data) throws IOException {
            SessionRegistry registry = SessionRegistry.open(JsonSessionStore.in(data));
            Set<String> chats = registry.snapshot().stream().map(SessionEntry::sessionId).collect(Collectors.toSet());
            PictureStore pictures = PictureStore.in(data, chats);
            AgentPictureFile files = new AgentPictureFile(ProtectedPaths.forThisMachine(data.data()));
            return new ChatStores(registry, JsonlTimelineStore.in(data), pictures,
                    new PictureCopies(files::read, pictures));
        }
    }

    /** As the last of the others, with chats in a temporary directory, removed when the server stops. */
    static CrawdadServer startWithThrowawayChats(ServiceConfig config, String staticRoot, AgentAdapter adapter,
            Optional<NetworkCertificate> certificate, DeviceRegistry devices, ConnectionRegistry connections,
            PairingCodes codes, Heartbeat heartbeat, Optional<OwnPackage> ui, NewChatMode newChats,
            FolderTrust trust) throws Exception {
        Path temporary = Files.createTempDirectory("crawdad-chats-");
        try {
            DataDirectory data = new DataDirectory(temporary.resolve("data"), temporary.resolve("run"));
            // Nothing is installed there, so /speech says so.
            CrawdadServer started = start(config, staticRoot, adapter, certificate, devices, connections, codes,
                    heartbeat, ui, newChats, trust, ChatStores.in(data), Speech.in(data.data()), Changes.none());
            started.whenStopped(() -> deleteQuietly(temporary));
            return started;
        } catch (Exception e) {
            deleteQuietly(temporary);
            throw e;
        }
    }

    /** For a start that does not say where the data of the service is: no free mode is available. */
    private static NewChatMode noFreeModes(AgentAdapter adapter) {
        Path anywhere = Path.of("").toAbsolutePath();
        return new NewChatMode(new ModePolicy(Mode.checked(adapter.modes(), adapter.hidesPaths()), anywhere, anywhere, anywhere),
                NewChatModeStore.inMemory(), "", anywhere, InstantSource.system());
    }

    /** For a start that does not say what the agent reads: a folder that is trusted and lists nothing of the agent. */
    static FolderTrust trustedFolder() throws IOException {
        Path anywhere = Path.of("").toAbsolutePath();
        FolderTrust trust = new FolderTrust("fake", new FakeAgentAdapter(anywhere), anywhere,
                FolderTrustStore.inMemory(), Clock.systemUTC());
        Device nobody = new Device("nobody", "nobody", null, Listener.LOOPBACK, Instant.EPOCH, null, null, null, null);
        try {
            FolderTrustPage shown = trust.ask().page(null);
            trust.give(new FolderTrustGive(shown.adapter(), shown.folder(), shown.fingerprint()), nobody, id -> true);
        } catch (RepositoryConfigurationException e) {
            throw new IOException(e);
        }
        return trust;
    }

    /**
     * As the others, with {@code newChats}: the modes of {@code adapter} the owner can choose ({@code SES-31}) and the
     * one of a new chat; with {@code trust} in the working folder, without which the agent gets no text; and with the
     * chats of {@code stores}; and with {@code speech} and {@code changes}, which are stopped with the server. From
     * now on a revocation in {@code devices} resets the free modes, takes the trust back and drops the recordings of
     * the device and its pictures without a message ({@code SES-35}, {@code TRUST-10}, {@code SPEECH-8}, {@code PIC-14}).
     */
    static CrawdadServer start(ServiceConfig config, String staticRoot, AgentAdapter adapter,
            Optional<NetworkCertificate> certificate, DeviceRegistry devices, ConnectionRegistry connections,
            PairingCodes codes, Heartbeat heartbeat, Optional<OwnPackage> ui, NewChatMode newChats,
            FolderTrust trust, ChatStores stores, Speech speech, Changes changes) throws Exception {
        boolean hasNetworkAddress = !config.host().equals(ServiceConfig.DEFAULT_HOST);
        if (hasNetworkAddress != certificate.isPresent()) {
            throw new IllegalArgumentException(hasNetworkAddress
                    ? "The network address " + config.host() + " needs a certificate"
                    : "A certificate needs a network address");
        }
        Server server = new Server();
        // Answers the server writes itself, before or instead of the handlers, carry the headers too (HTTP-3).
        server.setErrorHandler(new SecurityHeaders.ErrorPages());
        ServerConnector loopback = new ServerConnector(server, new HttpConnectionFactory(httpConfiguration()));
        loopback.setHost(ServiceConfig.DEFAULT_HOST);
        loopback.setPort(config.port());
        server.addConnector(loopback);
        Network network = null;
        if (certificate.isPresent()) {
            network = addNetwork(server, config, certificate.get());
        }
        CrawdadServer crawdad = new CrawdadServer(server, loopback, network, adapter, newChats, trust, stores,
                changes, devices, connections, heartbeat, codes);
        ResourceHandler files = new ResourceHandler();
        Resource root = ResourceFactory.of(files).newClassLoaderResource(staticRoot);
        if (root == null || !root.exists()) {
            throw new IllegalStateException("Client files not found on the classpath: " + staticRoot);
        }
        files.setBaseResource(root);
        files.setWelcomeFiles(List.of("index.html"));
        files.setDirAllowed(false);

        WebSocketUpgradeHandler webSocket = WebSocketUpgradeHandler.from(server, container -> {
            container.setMaxTextMessageSize(MAX_TEXT_MESSAGE_SIZE);
            container.setIdleTimeout(heartbeat.jettyIdleTimeout());
            container.addMapping(WEBSOCKET_PATH, crawdad::createWebSocket);
        });
        // The built-in UI package; the service may have none yet.
        Resource defaultUi = root.resolve("ui/");
        UiPackageHandler uiPackages = new UiPackageHandler(new KnownPaths(files, root), ui,
                defaultUi != null && defaultUi.isDirectory() ? defaultUi : null,
                request -> PairingHandler.deviceOf(request,
                        crawdad.siteFor(request.getConnectionMetaData().getConnector()), devices).isPresent());
        // Pairing answers carry the security headers of the page too. Every other GET passes the Host check
        // (HTTP-5) before it reaches the files and the UI packages.
        PairingHandler pairing = new PairingHandler(new HostCheck(uiPackages, crawdad::siteFor), codes, devices,
                crawdad::siteFor, crawdad::askToConfirm);
        PicturesHandler pictures = new PicturesHandler(pairing, stores.pictures(), crawdad.chats::isShown, devices,
                crawdad::siteFor);
        SpeechHandler recordings = new SpeechHandler(pictures, speech, devices, crawdad::siteFor);
        webSocket.setHandler(new SecurityHeaders(recordings));
        server.setHandler(webSocket);
        devices.whenRevoked(revokedAt -> {
            crawdad.takeBack(revokedAt);
            recordings.dropRevoked();
            stores.pictures().revoke(devices::isActive);
        });
        server.addEventListener(new LifeCycle.Listener() {
            /** Before the connections close: an answer cut now is interrupted, not left by its client. */
            @Override
            public void lifeCycleStopping(LifeCycle event) {
                crawdad.chats.shutDown();
                crawdad.changes.close();
                recordings.close();
            }
        });

        // Ctrl+C or a stop signal closes the port and open connections cleanly.
        server.setStopAtShutdown(true);
        try {
            openConnectors(server);
            server.start();
        } catch (Exception e) {
            stopAfterFailedStart(server, e);
            throw e;
        }
        return crawdad;
    }

    /**
     * An address the server cannot listen on. The operating system's own reason is in the language of the system
     * and does not tell a port in use from an address of another machine, so the service finds out which it is
     * ({@code START-4}, {@code START-5}); any other reason is not the owner's to fix and keeps the system's words.
     */
    public static final class CannotListenException extends IOException {

        private static final long serialVersionUID = 1L;

        /** Why the address cannot be listened on. */
        public enum Reason {
            /** No interface of this machine has the address ({@code START-4}). */
            NOT_AN_ADDRESS_OF_THIS_MACHINE,
            /** Another program listens on the port ({@code START-5}). */
            PORT_IN_USE,
            /** Anything else, told in the system's words ({@code START-8}). */
            OTHER
        }

        private final Reason reason;

        CannotListenException(String message, Reason reason, Throwable cause) {
            super(message, cause);
            this.reason = reason;
        }

        public Reason reason() {
            return reason;
        }
    }

    /** How long a probe of a port in use waits for the program that listens on it. */
    private static final int PORT_PROBE_MILLIS = 500;

    /**
     * Binds every connector before the server starts, so that a port in use or a foreign address is told
     * by its address; the ones bound before a failure are closed again. Another port is never tried instead
     * ({@code START-5}): the owner's devices know this one.
     */
    private static void openConnectors(Server server) throws CannotListenException {
        for (Connector connector : server.getConnectors()) {
            ServerConnector bound = (ServerConnector) connector;
            try {
                bound.open();
            } catch (IOException e) {
                for (Connector other : server.getConnectors()) {
                    ((ServerConnector) other).close();
                }
                throw cannotListen(bound.getHost(), bound.getPort(), e);
            }
        }
    }

    /**
     * The IPv4 address the network connector listens on: a name of {@code --host} can resolve to an IPv6 address
     * first, which the service does not serve ({@code NET-3}). The options have checked that one exists.
     */
    private static String ipv4Of(String host) throws UnknownHostException {
        for (InetAddress address : InetAddress.getAllByName(host)) {
            if (address instanceof Inet4Address) {
                return address.getHostAddress();
            }
        }
        throw new UnknownHostException(host + " has no IPv4 address");
    }

    /** The first port a user who is not root may listen on, by default; Linux tells its own value. */
    private static final int FIRST_UNPRIVILEGED_PORT = 1024;

    private static final Path UNPRIVILEGED_PORT_START = Path.of("/proc/sys/net/ipv4/ip_unprivileged_port_start");

    private static CannotListenException cannotListen(String host, int port, IOException failure) {
        String where = "Cannot listen on " + host + ":" + port + ": ";
        InetAddress address;
        try {
            address = InetAddress.getByName(host);
        } catch (UnknownHostException e) {
            address = null;
        }
        if (address != null && !isOfThisMachine(address)) {
            return new CannotListenException(where + host + " is not an address of this machine; check that the "
                    + "network it belongs to, such as a VPN, is up",
                    CannotListenException.Reason.NOT_AN_ADDRESS_OF_THIS_MACHINE, failure);
        }
        // The address is this machine's, so the port is what fails: taken, unless it needs privileges.
        if (address != null && port != 0 && (listensThere(address, port) || port >= firstUnprivilegedPort())) {
            return new CannotListenException(where + "the port is in use; stop the program that uses it or start "
                    + "with --port <number>", CannotListenException.Reason.PORT_IN_USE, failure);
        }
        Throwable reason = failure.getCause() == null ? failure : failure.getCause();
        return new CannotListenException(where + LogText.safe(String.valueOf(reason.getMessage())),
                CannotListenException.Reason.OTHER, failure);
    }

    /** Below this port a user who is not root cannot listen, so a failure there may be for privileges. */
    private static int firstUnprivilegedPort() {
        try {
            return Integer.parseInt(Files.readString(UNPRIVILEGED_PORT_START).strip());
        } catch (IOException | NumberFormatException e) {
            return FIRST_UNPRIVILEGED_PORT;
        }
    }

    private static boolean isOfThisMachine(InetAddress address) {
        if (address.isLoopbackAddress()) {
            return true;
        }
        try {
            return NetworkInterface.getByInetAddress(address) != null;
        } catch (SocketException e) {
            // Without the list of interfaces the address is taken as this machine's; the reason is then the system's.
            return true;
        }
    }

    /** Whether a program accepts connections on the port, which tells it is taken even below the free ports. */
    private static boolean listensThere(InetAddress address, int port) {
        try (Socket probe = new Socket()) {
            probe.connect(new InetSocketAddress(address, port), PORT_PROBE_MILLIS);
            return true;
        } catch (IOException e) {
            return false;
        }
    }

    /** Leaves no thread or port behind a start that failed. */
    private static void stopAfterFailedStart(Server server, Exception failure) {
        try {
            server.stop();
        } catch (Exception e) {
            failure.addSuppressed(e);
        }
        for (Connector connector : server.getConnectors()) {
            ((ServerConnector) connector).close();
        }
    }

    /**
     * The HTTP settings of both addresses. An ambiguous path, such as {@code //}, an encoded {@code /}, {@code \}
     * or dot segment, or a character a path may not hold, such as a backslash, reaches the handlers, which answer
     * it 404 like any path {@code HTTP-1} does not list ({@code UIPKG-5}), instead of the 400 Jetty writes by
     * default. No handler serves a file for it.
     */
    private static HttpConfiguration httpConfiguration() {
        HttpConfiguration http = new HttpConfiguration();
        http.setUriCompliance(UriCompliance.DEFAULT.with("HTTP-1",
                UriCompliance.Violation.AMBIGUOUS_EMPTY_SEGMENT,
                UriCompliance.Violation.AMBIGUOUS_PATH_SEGMENT,
                UriCompliance.Violation.AMBIGUOUS_PATH_SEPARATOR,
                UriCompliance.Violation.AMBIGUOUS_PATH_PARAMETER,
                UriCompliance.Violation.AMBIGUOUS_PATH_ENCODING,
                UriCompliance.Violation.SUSPICIOUS_PATH_CHARACTERS,
                UriCompliance.Violation.ILLEGAL_PATH_CHARACTERS));
        return http;
    }

    /**
     * A TLS-only connector on {@code --host}: plain HTTP there fails the TLS handshake, with no redirect.
     * {@link ServerNameCheck} answers 400 to a {@code Host} that differs from the TLS server name, or that
     * the certificate does not name.
     */
    private static Network addNetwork(Server server, ServiceConfig config, NetworkCertificate certificate)
            throws GeneralSecurityException, IOException {
        // The key store lives only in memory; the password just satisfies the API.
        String password = UUID.randomUUID().toString();
        SslContextFactory.Server tls = new SslContextFactory.Server();
        tls.setKeyStore(certificate.keyStore(password.toCharArray()));
        tls.setKeyStorePassword(password);
        tls.setIncludeProtocols("TLSv1.3", "TLSv1.2");

        HttpConfiguration https = httpConfiguration();
        https.addCustomizer(new ServerNameCheck());
        ServerConnector connector = new ServerConnector(server,
                new SslConnectionFactory(tls, HttpVersion.HTTP_1_1.asString()), new HttpConnectionFactory(https));
        connector.setHost(ipv4Of(config.host()));
        connector.setPort(config.port());
        connector.setIdleTimeout(NETWORK_IDLE_TIMEOUT.toMillis());
        server.addConnector(connector);
        server.addBean(new NetworkConnectionLimit(MAX_NETWORK_CONNECTIONS, connector));
        return new Network(connector, certificate.addressName(), tls);
    }

    /** The address to open in a browser on this machine, such as {@code http://127.0.0.1:8460/}. */
    public URI address() {
        return guardFor(loopback).address();
    }

    /** The address for other devices, such as {@code https://laptop.ts.net:8460/}; none without {@code --host}. */
    public Optional<URI> networkAddress() {
        return Optional.ofNullable(network).map(n -> guardFor(n.connector()).address());
    }

    /** How long a connection to the network address may stay silent; none without {@code --host}. */
    Optional<Duration> networkIdleTimeout() {
        return Optional.ofNullable(network).map(n -> Duration.ofMillis(n.connector().getIdleTimeout()));
    }

    /** How WebSockets are kept alive. */
    Heartbeat heartbeat() {
        return heartbeat;
    }

    /** Jetty's own idle timeout of a WebSocket, a backstop behind {@link Heartbeat#idleTimeout}. */
    Duration webSocketIdleTimeout() {
        return ((WebSocketUpgradeHandler) server.getHandler()).getServerWebSocketContainer().getIdleTimeout();
    }

    /** The TLS context of the network address, for reloading a renewed certificate. */
    Optional<SslContextFactory.Server> networkTls() {
        return Optional.ofNullable(network).map(Network::tls);
    }

    /** Runs {@code action} once the server has stopped, also when it is stopped by Ctrl+C. */
    void whenStopped(Runnable action) {
        server.addEventListener(new LifeCycle.Listener() {
            @Override
            public void lifeCycleStopped(LifeCycle event) {
                action.run();
            }
        });
    }

    public void stop() throws Exception {
        server.stop();
    }

    /** Waits until the server stops. */
    public void join() throws InterruptedException {
        server.join();
    }

    /** The guard of the connector a request arrived on; the port is the one actually bound. */
    private OriginGuard guardFor(Connector connector) {
        return siteFor(connector).guard();
    }

    /** The connector a request arrived on as pairing sees it; the port is the one actually bound. */
    private Site siteFor(Connector connector) {
        if (network != null && connector == network.connector()) {
            int port = network.connector().getLocalPort();
            return new Site(new OriginGuard("https", network.name(), port), Listener.NETWORK, true, port);
        }
        int port = loopback.getLocalPort();
        return new Site(new OriginGuard("http", ServiceConfig.DEFAULT_HOST, port), Listener.LOOPBACK, false, port);
    }

    /**
     * Accepts the handshake only from the page this connector serves, 403 otherwise, and only with a key
     * paired on this connector, 401 otherwise. The key check and the registration of the connection hold
     * the registry's monitor, so a revocation sees either no connection or one it can close.
     */
    private Object createWebSocket(ServerUpgradeRequest request, ServerUpgradeResponse response,
            Callback callback) {
        Site site = siteFor(request.getConnectionMetaData().getConnector());
        String address = Request.getRemoteAddr(request);
        String origin = request.getHeaders().get(HttpHeader.ORIGIN);
        String host = request.getHeaders().get(HttpHeader.HOST);
        if (!site.guard().allows(origin, host)) {
            refusals.warn(address, "WebSocket refused: Origin={0}, Host={1}", origin, host);
            Response.writeError(request, response, callback, 403);
            return null;
        }
        Endpoint endpoint = null;
        Device device = null;
        synchronized (devices) {
            Optional<KeyedDevice> found = PairingHandler.deviceOf(request, site, devices);
            if (found.isPresent()) {
                device = found.get().device();
                recordLogin(device, address, request.getHeaders().get(HttpHeader.USER_AGENT));
                endpoint = new Endpoint(chats, newChats, this::setNewChatMode, folder, connections,
                        device, server.getScheduler(), heartbeat, this::answerToConfirm, changes);
                connections.register(device.id(), endpoint);
            }
        }
        if (endpoint == null) {
            refusals.warn(address, "WebSocket refused: no valid device key");
            Response.writeError(request, response, callback, 401);
            return null;
        }
        LOG.log(Level.INFO, "Device connected: {0} from {1}", LogText.safe(device.name()), LogText.safe(address));
        return endpoint;
    }

    /**
     * Sets the mode of a new chat as {@code device} asked and tells every connection ({@code SES-34}); returns the
     * error that says why not, if so. It holds the registry's monitor: a device revoked meanwhile cannot undo the
     * reset of {@link #resetModes}.
     */
    private Optional<ProtocolMessage.Error> setNewChatMode(Device device, String modeId) {
        synchronized (devices) {
            if (!devices.isActive(device.id())) {
                return Optional.of(new ProtocolMessage.Error(null, ErrorCode.DEVICE_UNPAIRED,
                        "The device is not paired any more"));
            }
            if (!newChats.available(modeId)) {
                return Optional.of(new ProtocolMessage.Error(null, ErrorCode.MODE_UNAVAILABLE,
                        "The mode is not available: " + modeId));
            }
            String before = newChats.id();
            try {
                if (!newChats.set(modeId, device.id())) {
                    return Optional.empty();
                }
            } catch (IOException e) {
                LOG.log(Level.WARNING, "The mode of new chats cannot be saved: " + LogText.cause(e));
                return Optional.of(new ProtocolMessage.Error(null, ErrorCode.NEW_CHAT_MODE_NOT_SAVED,
                        "The mode of new chats could not be saved"));
            }
            LOG.log(Level.INFO, "The mode of new chats changed from {0} to {1} on {2}", before, modeId,
                    LogText.safe(device.name()));
            settingsChanged();
            return Optional.empty();
        }
    }

    /** What a revoked device may have loosened; called under the registry's monitor. */
    private void takeBack(Instant revokedAt) {
        // First of all: whatever still comes from the connections of the device changes nothing.
        endpoints().stream().filter(endpoint -> !devices.isActive(endpoint.device.id())).forEach(Endpoint::revoke);
        resetModes(revokedAt);
        folder.takeBackAll();
        // A wait for a confirmation needs somebody to confirm (PAIR-18).
        if (!devices.hasActive()) {
            codes.noConfirmer();
        }
    }

    /**
     * Asks every connection of an active device open now to confirm the new device of {@code confirmation}, and tells
     * them how the wait ended; tells every connection of an active device when the device is paired.
     */
    private void askToConfirm(PairingHandler.Confirmation confirmation) {
        PairingCodes.Attempt.Waiting waiting = confirmation.waiting();
        String userAgent = confirmation.userAgent() == null || confirmation.userAgent().isEmpty() ? null
                : LogText.safe(confirmation.userAgent());
        ProtocolMessage.PairingRequest request = new ProtocolMessage.PairingRequest(waiting.requestId(),
                LogText.safe(confirmation.name()), LogText.safe(waiting.address()), userAgent, waiting.check(),
                Math.toIntExact(Math.max(0, waiting.expiresIn().toSeconds())));
        List<Endpoint> asked = activeEndpoints();
        asked.forEach(endpoint -> endpoint.send(request));
        confirmation.ended().thenAccept(ended -> {
            String device = switch (waiting.decision().getNow(null)) {
                case PairingCodes.Decision.Confirmed confirmed when ended.outcome().equals("confirmed") ->
                        confirmed.device();
                case PairingCodes.Decision.Declined declined -> declined.device();
                case null, default -> null;
            };
            ProtocolMessage.PairingClosed closed =
                    new ProtocolMessage.PairingClosed(waiting.requestId(), ended.outcome(), device);
            asked.forEach(endpoint -> endpoint.send(closed));
            if (ended.outcome().equals("confirmed")) {
                ProtocolMessage.PairingNotice notice = new ProtocolMessage.PairingNotice(LogText.safe(ended.name()),
                        LogText.safe(waiting.address()), Instant.now().toString());
                activeEndpoints().forEach(endpoint -> endpoint.send(notice));
            }
        });
    }

    /** The answer of a connection of {@code device}; it counts only while the device is active. */
    private boolean answerToConfirm(Device device, String requestId, boolean confirm) {
        synchronized (devices) {
            return devices.isActive(device.id()) && codes.answer(requestId, confirm, device.id(), device.name());
        }
    }

    private List<Endpoint> activeEndpoints() {
        synchronized (devices) {
            return endpoints().stream().filter(endpoint -> devices.isActive(endpoint.device.id())).toList();
        }
    }

    /** Everyone is told that the folder became trusted or untrusted; without the trust no session goes on. */
    private void trustChanged(boolean trusted) {
        endpoints().forEach(endpoint -> endpoint.trustChanged(trusted));
        changes.trustChanged(trusted);
        if (!trusted) {
            chats.trustLost();
        }
    }

    /**
     * Stops the answers to texts of the revoked device ({@code SES-14}) and puts every free mode back to the safe one
     * ({@code SES-35}); called under the registry's monitor. The clients hear of every reset, one may show a
     * subchat in a free mode that is not created yet, and only once every chat is in the safe mode ({@code SES-50}).
     */
    private void resetModes(Instant revokedAt) {
        int settings = newChats.reset(revokedAt);
        int reset = chats.deviceRevoked(device -> !devices.isActive(device.id()), revokedAt);
        settingsChanged();
        if (reset + settings > 0) {
            LOG.log(Level.INFO, "Free modes were reset after a device was revoked: {0} chats, {1} settings",
                    String.valueOf(reset), String.valueOf(settings));
        }
    }

    /** Tells every connection; called under the registry's monitor, so that no change overtakes another. */
    private void settingsChanged() {
        String modeId = newChats.id();
        String resetId = newChats.resetId();
        endpoints().forEach(endpoint -> endpoint.settingsChanged(modeId, resetId));
    }

    private List<Endpoint> endpoints() {
        return connections.all().stream().filter(Endpoint.class::isInstance).map(Endpoint.class::cast).toList();
    }

    /** The last login is for the owner to read; a disk that fails to keep it does not cost the connection. */
    private void recordLogin(Device device, String address, String userAgent) {
        try {
            devices.recordLogin(device.id(), address, userAgent);
        } catch (IOException e) {
            // The cause names the file, never the key.
            LOG.log(Level.WARNING, "Could not record the login of " + LogText.safe(device.name()) + " from "
                    + LogText.safe(address), e);
        }
    }

    /**
     * Adds the security headers of the client page to every answer of the handler it wraps, a 404 for a
     * missing file included; {@link ErrorPages} adds them to the answers the server writes without it. The
     * policy allows nothing inline, so the built client must have no inline script or style.
     */
    static final class SecurityHeaders extends Handler.Wrapper {

        private static final List<HttpField> HEADERS = List.of(
                new PreEncodedHttpField("Content-Security-Policy", "default-src 'self'; script-src 'self'; "
                        + "connect-src 'self'; object-src 'none'; base-uri 'none'; frame-ancestors 'none'; "
                        + "form-action 'self'"),
                new PreEncodedHttpField("X-Content-Type-Options", "nosniff"),
                new PreEncodedHttpField("Referrer-Policy", "no-referrer"),
                new PreEncodedHttpField("Cross-Origin-Opener-Policy", "same-origin"));

        SecurityHeaders(Handler handler) {
            super(handler);
        }

        @Override
        public boolean handle(Request request, Response response, Callback callback) throws Exception {
            // Set before the wrapped handler runs: the 404 the server writes after it keeps them.
            HEADERS.forEach(response.getHeaders()::put);
            return super.handle(request, response, callback);
        }

        /**
         * The error pages of the server, with the security headers: they are also written for a request no
         * handler sees, such as a bad {@code Host} (400), a URI too long (414) or headers too large (431).
         */
        static final class ErrorPages extends ErrorHandler {

            @Override
            public boolean handle(Request request, Response response, Callback callback) throws Exception {
                HEADERS.forEach(response.getHeaders()::put);
                return super.handle(request, response, callback);
            }
        }
    }

    /**
     * Jetty's listener for one accepted WebSocket; hands frames to a {@link ClientConnection}, pings the
     * client and closes the connection once the client has been silent too long, as {@link Heartbeat} says.
     * What may wait for a file or for the adapter runs on a thread of the connection, in order, never on Jetty's
     * thread: the pongs of the client must still be read meanwhile. Texts are answered on threads of their chats.
     * Public because Jetty calls the listener methods only on a public class.
     */
    public static final class Endpoint implements Session.Listener.AutoDemanding, ConnectionRegistry.Connection {

        /** A close asked for before the connection opened. */
        private record PendingClose(int statusCode, String reason) {}

        private final Chats chats;
        private final NewChatMode newChats;
        private final BiFunction<Device, String, Optional<ProtocolMessage.Error>> setNewChatMode;
        private final FolderGate folder;
        private final ConnectionRegistry connections;
        private final Device device;
        private final Scheduler scheduler;
        private final Heartbeat heartbeat;
        private final ClientConnection.PairingAnswers pairingAnswers;
        private final Changes changes;
        /** Null until open; guarded by {@code this}, like the fields up to {@link #idleCheck}. */
        private Session session;
        private PendingClose pendingClose;
        private boolean ended;
        private Scheduler.Task nextPing;
        private Scheduler.Task idleCheck;
        /** {@link System#nanoTime()} when the last frame came from the client. */
        private volatile long lastHeard;
        private volatile ClientConnection connection;
        /**
         * Handles the messages of this connection in the order they came. Answers to requests and
         * {@code turn.stop} do not wait here: they must reach the agent at once ({@code MSG-20}).
         */
        private final ExecutorService conversation =
                Executors.newSingleThreadExecutor(Thread.ofVirtual().name("crawdad-conversation").factory());
        /** Runs the questions about trust in the folder, which the client may ask while the agent answers. */
        private final ExecutorService questions =
                Executors.newSingleThreadExecutor(Thread.ofVirtual().name("crawdad-trust").factory());

        Endpoint(Chats chats, NewChatMode newChats,
                BiFunction<Device, String, Optional<ProtocolMessage.Error>> setNewChatMode, FolderGate folder,
                ConnectionRegistry connections, Device device, Scheduler scheduler, Heartbeat heartbeat,
                ClientConnection.PairingAnswers pairingAnswers, Changes changes) {
            this.changes = changes;
            this.pairingAnswers = pairingAnswers;
            this.chats = chats;
            this.newChats = newChats;
            this.setNewChatMode = setNewChatMode;
            this.folder = folder;
            this.connections = connections;
            this.device = device;
            this.scheduler = scheduler;
            this.heartbeat = heartbeat;
        }

        @Override
        public void onWebSocketOpen(Session session) {
            synchronized (this) {
                this.session = session;
                if (pendingClose != null) {
                    // Closed before it opened, as by a revocation right after the key check: no conversation.
                    session.close(pendingClose.statusCode(), pendingClose.reason(),
                            org.eclipse.jetty.websocket.api.Callback.NOOP);
                    return;
                }
                lastHeard = System.nanoTime();
                nextPing = scheduler.schedule(this::ping, heartbeat.pingInterval().toNanos(), TimeUnit.NANOSECONDS);
                idleCheck = scheduler.schedule(this::checkIdle, heartbeat.idleTimeout().toNanos(),
                        TimeUnit.NANOSECONDS);
            }
            connection = new ClientConnection(chats, newChats, modeId -> setNewChatMode.apply(device, modeId),
                    folder, device, text -> session.sendText(text,
                            org.eclipse.jetty.websocket.api.Callback.from(() -> {}, Endpoint::logSendFailure)),
                    pairingAnswers, changes);
            converse(connection::open);
        }

        @Override
        public void close(int statusCode, String reason) {
            Session open;
            synchronized (this) {
                if (session == null) {
                    pendingClose = new PendingClose(statusCode, reason);
                    return;
                }
                open = session;
            }
            open.close(statusCode, reason, org.eclipse.jetty.websocket.api.Callback.NOOP);
        }

        /** Nothing to tell before the connection opens: it reads the setting then. */
        private void settingsChanged(String modeId, String resetId) {
            ClientConnection open = connection;
            if (open != null) {
                open.settingsChanged(modeId, resetId);
            }
        }

        private void trustChanged(boolean trusted) {
            ClientConnection open = connection;
            if (open != null) {
                open.trustChanged(trusted);
            }
        }

        /** Nothing to tell before the connection opens: what is told before that is not for it. */
        private void send(ProtocolMessage message) {
            ClientConnection open = connection;
            if (open != null) {
                open.send(message);
            }
        }

        private void revoke() {
            ClientConnection open = connection;
            if (open != null) {
                open.revoke();
            }
        }

        @Override
        public void onWebSocketText(String text) {
            heard();
            if (connection == null) {
                // Closed before it opened: there is no conversation.
                return;
            }
            if (!connection.started()) {
                // Before service.ready: the frame waits in the queue until that is sent.
                converse(() -> connection.receive(text));
                return;
            }
            if (hasEnded()) {
                return;
            }
            try {
                connection.receive(text, this::converse, step -> run(questions, step));
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "The conversation failed", e);
            }
        }

        private synchronized boolean hasEnded() {
            return ended;
        }

        /** Hands {@code step} to the thread of the conversation. */
        private void converse(Runnable step) {
            run(conversation, step);
        }

        /** Hands {@code step} to {@code thread}; after the connection has ended there is none. */
        private void run(ExecutorService thread, Runnable step) {
            try {
                thread.execute(() -> {
                    if (hasEnded()) {
                        // Messages still queued when the connection ended are dropped.
                        return;
                    }
                    try {
                        step.run();
                    } catch (RuntimeException e) {
                        LOG.log(Level.WARNING, "The conversation failed", e);
                    }
                });
            } catch (RejectedExecutionException e) {
                LOG.log(Level.DEBUG, "A frame came after the connection ended");
            }
        }

        /** Not a message of the protocol, but traffic all the same. */
        @Override
        public void onWebSocketBinary(ByteBuffer payload, org.eclipse.jetty.websocket.api.Callback callback) {
            heard();
            callback.succeed();
        }

        /** Overriding this turns off Jetty's automatic answer, so the pong is sent here. */
        @Override
        public void onWebSocketPing(ByteBuffer payload) {
            heard();
            Session open;
            synchronized (this) {
                open = session;
            }
            open.sendPong(payload, org.eclipse.jetty.websocket.api.Callback.from(() -> {}, Endpoint::logSendFailure));
        }

        @Override
        public void onWebSocketPong(ByteBuffer payload) {
            heard();
        }

        private void heard() {
            lastHeard = System.nanoTime();
        }

        /** Sends a ping and schedules the next one, until the connection ends. */
        private void ping() {
            Session open;
            synchronized (this) {
                if (ended) {
                    return;
                }
                open = session;
                nextPing = scheduler.schedule(this::ping, heartbeat.pingInterval().toNanos(), TimeUnit.NANOSECONDS);
            }
            open.sendPing(ByteBuffer.allocate(0),
                    org.eclipse.jetty.websocket.api.Callback.from(() -> {}, Endpoint::logSendFailure));
        }

        /**
         * Closes a connection the client has been silent on for {@link Heartbeat#idleTimeout}; otherwise checks
         * again when it would be. A client that has gone without a word does not answer the close either, so
         * the connection is dropped as soon as the close frame is out.
         */
        private void checkIdle() {
            long left = heartbeat.idleTimeout().toNanos() - (System.nanoTime() - lastHeard);
            Session open;
            synchronized (this) {
                if (ended) {
                    return;
                }
                if (left > 0) {
                    idleCheck = scheduler.schedule(this::checkIdle, left, TimeUnit.NANOSECONDS);
                    return;
                }
                ended = true;
                conversation.shutdown();
                questions.shutdown();
                nextPing.cancel();
                open = session;
            }
            LOG.log(Level.INFO, "WebSocket silent for {0} s, closing it",
                    String.valueOf(heartbeat.idleTimeout().toSeconds()));
            open.close(StatusCode.SHUTDOWN, "idle",
                    org.eclipse.jetty.websocket.api.Callback.from(open::disconnect, failure -> open.disconnect()));
        }

        /**
         * Stops the pings and the idle check once the connection has ended, and tells the chats at once; what is
         * still queued is dropped (converse).
         */
        private void end() {
            synchronized (this) {
                ended = true;
                conversation.shutdown();
                questions.shutdown();
                if (nextPing != null) {
                    nextPing.cancel();
                }
                if (idleCheck != null) {
                    idleCheck.cancel();
                }
            }
            ClientConnection open = connection;
            if (open == null) {
                return;
            }
            try {
                open.end();
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "The end of a connection failed", e);
            }
        }

        @Override
        public void onWebSocketError(Throwable cause) {
            end();
            if (isClientGone(cause)) {
                LOG.log(Level.INFO, "WebSocket client disconnected: {0}", LogText.safe(cause.toString()));
            } else {
                LOG.log(Level.WARNING, "WebSocket error", cause);
            }
        }

        @Override
        public void onWebSocketClose(int statusCode, String reason, org.eclipse.jetty.websocket.api.Callback callback) {
            end();
            connections.unregister(device.id(), this);
            // The reason comes from the client.
            LOG.log(Level.INFO, "WebSocket closed: {0} {1}", String.valueOf(statusCode), LogText.safe(reason));
            callback.succeed();
        }

        /** A client that left mid-send is routine: one line, no stack trace. */
        private static void logSendFailure(Throwable failure) {
            if (isClientGone(failure)) {
                LOG.log(Level.INFO, "WebSocket send skipped, the client has disconnected: {0}",
                        LogText.safe(failure.toString()));
            } else {
                LOG.log(Level.WARNING, "WebSocket send failed", failure);
            }
        }

        /** Jetty marks errors of a closed peer as {@link QuietException}. */
        static boolean isClientGone(Throwable failure) {
            return failure instanceof QuietException || failure instanceof ClosedChannelException;
        }
    }
}
