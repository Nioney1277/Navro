package ac.navro.bridge.geyser;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

final class BridgeSession {
    static final String CHANNEL = "navro:backend_sync_v1";
    static final Set<String> ACTIONS = Set.of("debug", "debug2", "reload", "proxyping");
    private final Consumer<String> send, alert, reply;
    private String nonce;
    private long sequence;
    private boolean bridgeMode, closed;

    BridgeSession(Consumer<String> send, Consumer<String> alert, Consumer<String> reply) {
        this.send = send;
        this.alert = alert;
        this.reply = reply;
    }

    void receive(String message) {
        if (closed || message == null || message.length() > 8192) return;
        String[] fields = message.split("\\|", -1);
        if (fields.length == 2 && fields[0].equals("hello")) {
            try {
                if (!UUID.fromString(fields[1]).toString().equals(fields[1])) return;
            } catch (IllegalArgumentException invalid) { return; }
            nonce = fields[1];
            sequence = 0;
            bridgeMode = false;
            send.accept("gy_ready|" + nonce);
            send.accept("commands_ready|" + nonce);
            return;
        }
        if (nonce == null || fields.length < 3 || !nonce.equals(fields[1])) return;
        if (fields[0].equals("commands") && fields.length == 3) {
            bridgeMode = fields[2].equals("bridge");
        } else if (fields[0].equals("alert")) {
            String text = message.substring(("alert|" + nonce + "|").length());
            if (text.getBytes(StandardCharsets.UTF_8).length <= 4096) alert.accept(text);
        } else if (fields[0].equals("command_reply") && fields.length == 4 && ACTIONS.contains(fields[2])) {
            try {
                byte[] bytes = Base64.getDecoder().decode(fields[3]);
                if (bytes.length <= 4096) reply.accept(new String(bytes, StandardCharsets.UTF_8));
            } catch (IllegalArgumentException invalid) { }
        }
    }

    boolean command(String action, String target) {
        if (closed || nonce == null || !bridgeMode || !ACTIONS.contains(action)
                || target.length() > 64 || target.chars().anyMatch(Character::isISOControl)
                || action.equals("reload") && !target.isEmpty() || sequence == Long.MAX_VALUE) return false;
        send.accept("command|" + nonce + "|" + sequence++ + "|" + action + "|"
                + Base64.getEncoder().encodeToString(target.getBytes(StandardCharsets.UTF_8)));
        return true;
    }

    void close() { closed = true; nonce = null; bridgeMode = false; }
}
