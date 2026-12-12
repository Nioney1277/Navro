package ac.navro.bridge.geyser;
import io.netty.channel.Channel;
import io.netty.util.NetUtil;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.cloudburstmc.protocol.bedrock.BedrockPeer;
import org.cloudburstmc.protocol.bedrock.codec.BedrockCodec;
import org.cloudburstmc.protocol.bedrock.codec.v486.serializer.ScriptMessageSerializer_v486;
import org.cloudburstmc.protocol.bedrock.packet.ScriptMessagePacket;
import org.geysermc.event.subscribe.Subscribe;
import org.geysermc.geyser.api.command.Command;
import org.geysermc.geyser.api.command.CommandSource;
import org.geysermc.geyser.api.event.bedrock.SessionDisconnectEvent;
import org.geysermc.geyser.api.event.bedrock.SessionInitializeEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserDefineCommandsEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserPostInitializeEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserRegisterPermissionsEvent;
import org.geysermc.geyser.api.event.lifecycle.GeyserShutdownEvent;
import org.geysermc.geyser.api.extension.Extension;
import org.geysermc.geyser.api.util.TriState;
import org.geysermc.geyser.session.GeyserSession;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

public final class NavroBridgeExtension implements Extension {
    private static final String HANDLER = "navro_bridge";
    private final Map<GeyserSession, Link> links = new ConcurrentHashMap<>();
    private final Set<UUID> muted = ConcurrentHashMap.newKeySet();
    private final Map<String, Long> recentAlerts = new java.util.LinkedHashMap<>();
    private volatile Settings settings;
    private volatile boolean running;

    @Override public String rootCommand() { return "navro"; }

    @Subscribe
    public void initialize(GeyserPostInitializeEvent event) {
        try { settings = loadSettings(); running = true; }
        catch (Exception error) { logger().error("Cannot load Navro bridge configuration; bridge disabled", error); }
    }

    @Subscribe
    public void permissions(GeyserRegisterPermissionsEvent event) {
        for (String permission : Set.of("debug", "reload", "proxyping", "alerts")) {
            event.register("navrobridge." + permission, TriState.NOT_SET);
        }
    }

    @Subscribe
    public void commands(GeyserDefineCommandsEvent event) {
        for (String action : Set.of("debug", "debug2", "reload", "proxyping", "alert")) {
            String permission = action.equals("debug2") ? "debug" : action.equals("alert") ? "alerts" : action;
            event.register(Command.<CommandSource>builder(this).source(CommandSource.class).name(action)
                    .description("Navro " + action).permission("navrobridge." + permission)
                    .executor((source, command, args) -> execute(source, action, args)).build());
        }
    }

    private void execute(CommandSource source, String action, String[] args) {
        String permission = action.equals("debug2") ? "debug" : action.equals("alert") ? "alerts" : action;
        if (!source.hasPermission("navrobridge." + permission)) {
            source.sendMessage("You do not have permission to use this command."); return;
        }
        if (source.isConsole()) {
            if (!action.equals("reload") || args.length != 0) {
                source.sendMessage("Console usage: navro reload"); return;
            }
            try {
                Settings replacement = loadSettings();
                settings = replacement;
                running = true;
                links.forEach((session, link) -> { if (!replacement.trusts(link.peer)) detach(session, link); });
                source.sendMessage("Navro bridge configuration reloaded. Proxy configuration is unchanged.");
            } catch (Exception error) { source.sendMessage("Cannot reload Navro bridge configuration: " + error.getMessage()); }
            return;
        }
        if (action.equals("alert")) {
            if (args.length != 0 || source.playerUuid() == null) { source.sendMessage("Usage: /navro alert"); return; }
            UUID id = source.playerUuid();
            if (!muted.add(id)) { muted.remove(id); source.sendMessage("Navro alerts enabled."); }
            else source.sendMessage("Navro alerts muted for this connection.");
            return;
        }
        if (args.length > 1 || action.equals("reload") && args.length != 0 || (action.equals("debug") || action.equals("debug2")) && args.length != 1) {
            source.sendMessage("Usage: /navro " + action + (action.equals("reload") ? "" : action.startsWith("debug") ? " <player>" : " [player]")); return;
        }
        if (!(source.connection() instanceof GeyserSession session)) { source.sendMessage("No Geyser session."); return; }
        Link link = links.get(session);
        String target = args.length == 0 ? "" : args[0];
        session.executeInEventLoop(() -> {
            if (!running || link == null || links.get(session) != link || !link.bridge.command(action, target))
                source.sendMessage("Navro proxy command bridge is unavailable or commands.source is proxy.");
        });
    }

    @Subscribe
    public void session(SessionInitializeEvent event) {
        if (!running || !(event.connection() instanceof GeyserSession session)) return;
        var upstream = session.getUpstream().getSession();
        Settings current = settings;
        if (!(upstream.getSocketAddress() instanceof InetSocketAddress peer) || current == null || !current.trusts(peer)) return;
        if (upstream.isSubClient()) return;
        Channel channel = upstream.getPeer().getChannel();
        Link link = new Link(peer);
        link.bridge = new BridgeSession(message -> {
            if (!running || links.get(session) != link || !upstream.isConnected()) return;
            var packet = new ScriptMessagePacket();
            packet.setChannel(BridgeSession.CHANNEL); packet.setMessage(message);
            session.sendUpstreamPacket(packet);
        }, this::alert, session::sendMessage);
        if (links.putIfAbsent(session, link) != null) return;
        channel.eventLoop().execute(() -> {
            if (!running || links.get(session) != link || !upstream.isConnected()) return;
            try {
                link.originalCodec = upstream.getCodec();
                link.bridgeCodec = bridgeCodec(link.originalCodec);
                channel.pipeline().addBefore(BedrockPeer.NAME, HANDLER, new BridgePacketHandler(message ->
                        session.executeInEventLoop(() -> {
                            if (running && links.get(session) == link) link.bridge.receive(message);
                        })));
                upstream.setCodec(link.bridgeCodec);
            } catch (Exception error) {
                detach(session, link);
                logger().error("Cannot attach Navro bridge to Geyser session", error);
            }
        });
    }

    static BedrockCodec bridgeCodec(BedrockCodec original) {
        var builder = original.toBuilder();
        if (original.getPacketDefinition(ScriptMessagePacket.class) != null) {
            builder.updateSerializer(ScriptMessagePacket.class, ScriptMessageSerializer_v486.INSTANCE);
        } else {
            if (original.getPacketDefinition(0xb1) != null)
                throw new IllegalStateException("Bridge packet ID occupied in protocol " + original.getProtocolVersion());
            builder.registerPacket(ScriptMessagePacket::new, ScriptMessageSerializer_v486.INSTANCE,
                    0xb1, org.cloudburstmc.protocol.bedrock.data.PacketRecipient.BOTH);
        }
        return builder.build();
    }

    private synchronized void alert(String text) {
        Settings current = settings;
        if (!running || current == null) return;
        long now = System.nanoTime();
        recentAlerts.entrySet().removeIf(entry -> now - entry.getValue() > 1_000_000_000L);
        if (recentAlerts.containsKey(text)) return;
        if (recentAlerts.size() >= 1024) recentAlerts.remove(recentAlerts.keySet().iterator().next());
        recentAlerts.put(text, now);
        if (current.consoleAlerts) logger().info(text.replaceAll("[\\r\\n\\x00-\\x1F\\x7F]", " "));
        if (current.staffChatAlerts) {
            for (var connection : geyserApi().onlineConnections()) {
                if (connection instanceof GeyserSession session) session.executeInEventLoop(() -> {
                    UUID id = session.playerUuid();
                    if (running && id != null && session.hasPermission("navrobridge.alerts") && !muted.contains(id)) session.sendMessage(text);
                });
            }
        }
    }

    @Subscribe
    public void disconnect(SessionDisconnectEvent event) {
        if (event.connection() instanceof GeyserSession session) {
            Link link = links.get(session);
            if (link != null) detach(session, link);
            if (session.playerUuid() != null) muted.remove(session.playerUuid());
        }
    }

    private void detach(GeyserSession session, Link link) {
        if (!links.remove(session, link)) return;
        session.executeInEventLoop(link.bridge::close);
        var upstream = session.getUpstream().getSession();
        Channel channel = upstream.getPeer().getChannel();
        if (channel.eventLoop().isShuttingDown()) return;
        channel.eventLoop().execute(() -> {
            if (channel.pipeline().get(HANDLER) != null) channel.pipeline().remove(HANDLER);
            if (upstream.isConnected() && link.originalCodec != null && upstream.getCodec() == link.bridgeCodec)
                upstream.setCodec(link.originalCodec);
        });
    }

    @Subscribe
    public void shutdown(GeyserShutdownEvent event) {
        running = false;
        links.forEach(this::detach);
        muted.clear();
        synchronized (this) { recentAlerts.clear(); }
    }

    private Settings loadSettings() throws IOException {
        Files.createDirectories(dataFolder());
        Path file = dataFolder().resolve("config.yml");
        if (!Files.exists(file)) {
            try (InputStream input = getClass().getResourceAsStream("/config.yml")) {
                if (input == null) throw new IOException("Missing packaged config.yml");
                Files.copy(input, file);
            }
        }
        try (var reader = Files.newBufferedReader(file)) {
            Object root = new Yaml(new SafeConstructor(new LoaderOptions())).load(reader);
            return Settings.parse(root);
        }
    }

    static record Settings(Set<InetAddress> trusted, boolean consoleAlerts, boolean staffChatAlerts) {
        static Settings parse(Object root) {
            if (!(root instanceof Map<?, ?> config)) throw new IllegalArgumentException("Expected a YAML mapping");
            if (!(config.get("trusted-proxy-addresses") instanceof java.util.List<?> addresses))
                throw new IllegalArgumentException("trusted-proxy-addresses must be a list of numeric IP addresses");
            Set<InetAddress> trusted = new HashSet<>();
            for (Object value : addresses) {
                if (!(value instanceof String address)) throw new IllegalArgumentException("Invalid proxy address");
                InetAddress parsed = NetUtil.createInetAddressFromIpAddressString(address);
                if (parsed == null) throw new IllegalArgumentException("Expected a numeric proxy IP: " + address);
                trusted.add(parsed);
            }
            if (!(config.get("console-alerts") instanceof Boolean console)
                    || !(config.get("staff-chat-alerts") instanceof Boolean chat))
                throw new IllegalArgumentException("Alert settings must be booleans");
            return new Settings(Set.copyOf(trusted), console, chat);
        }
        boolean trusts(InetSocketAddress peer) { return peer.getAddress() != null && trusted.contains(peer.getAddress()); }
    }

    private static final class Link {
        final InetSocketAddress peer;
        BridgeSession bridge;
        BedrockCodec originalCodec, bridgeCodec;
        Link(InetSocketAddress peer) { this.peer = peer; }
    }
}
