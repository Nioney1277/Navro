package ac.navro.anticheat.util.diagnostics;

import static ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields;

import ac.navro.anticheat.data.ItemUseTracker;
import ac.navro.anticheat.player.PlayerSession;
import com.google.gson.Gson;
import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;


public final class ItemUseDiagnostics {
    private static final boolean ENABLED = Boolean.parseBoolean(System.getProperty(
            "navro.itemUseDiagnostics", System.getenv().getOrDefault("NAVRO_ITEM_USE_DIAGNOSTICS", "false")));
    private final PlayerSession session;
    private final ItemUseTracker<ItemData> tracker;
    private final String connection = ENABLED ? UUID.randomUUID().toString() : "";
    private long sequence, lastInputLog = Long.MIN_VALUE;
    private PlayerAuthInputPacket input;
    private boolean lastStart, lastUsing, lastConfirmed, lastPending, lastDurationReached;
    private float lastFactor = 1F;

    public ItemUseDiagnostics(PlayerSession session, ItemUseTracker<ItemData> tracker) {
        this.session = session;
        this.tracker = tracker;
    }

    public static boolean enabled() { return ENABLED; }

    public static Map<String, Object> item(ItemData item) {
        if (item == null) return fields("identifier", "null");
        return fields("identifier", item.getDefinition() == null ? null : item.getDefinition().getIdentifier(),
                "count", item.getCount(), "damage", item.getDamage(), "netId", item.getNetId());
    }

    public void beginInput(PlayerAuthInputPacket packet) {
        if (ENABLED) input = packet;
    }


    public void finishInput() {
        if (!ENABLED || input == null) return;
        try {
            boolean start = input.getInputData().contains(PlayerAuthInputData.START_USING_ITEM);
            boolean using = tracker.getPlayer().hasFlag(ItemUseTracker.USING_ITEM);
            boolean confirmed = tracker.isSlowdownConfirmed(), pending = tracker.hasPendingUseConfirmation();
            boolean duration = tracker.hasReachedUseDuration();
            float factor = tracker.getPredictionItemSlowdownFactor();
            boolean changed = start != lastStart || using != lastUsing || confirmed != lastConfirmed
                    || pending != lastPending || duration != lastDurationReached || factor != lastFactor;
            boolean active = using || confirmed || pending || factor != 1F;
            if (changed || active && (lastInputLog == Long.MIN_VALUE || session.player().tick() - lastInputLog >= 10)) {
                event("movement", "clientTick", input.getTick(), "startUsingItem", start,
                        "inputFlags", input.getInputData().toString(), "motion", String.valueOf(input.getMotion()),
                        "rawMoveVector", String.valueOf(input.getRawMoveVector()),
                        "position", String.valueOf(input.getPosition()), "delta", String.valueOf(input.getDelta()),
                        "rawOffset", session.authInputPackets().lastResult() == null ? null
                                : session.authInputPackets().lastResult().rawOffset());
                lastInputLog = session.player().tick();
            }
            lastStart = start; lastUsing = using; lastConfirmed = confirmed;
            lastPending = pending; lastDurationReached = duration; lastFactor = factor;
        } catch (RuntimeException ignored) {

        } finally { input = null; }
    }

    public void event(String event, Object... details) {
        if (!ENABLED) return;
        try {
            var p = session.player();
            var entry = fields("time", Instant.now().toString(), "session", connection, "seq", ++sequence,
                    "event", event, "player", p.getName(), "protocol", p.protocolVersion(), "tick", p.tick(),
                    "usingItem", tracker.getPlayer().hasFlag(ItemUseTracker.USING_ITEM),
                    "serverUsingItem", tracker.getPlayer().serverUsingItem(),
                    "confirmed", tracker.isSlowdownConfirmed(), "pendingConfirmation", tracker.hasPendingUseConfirmation(),
                    "acknowledgedUsing", tracker.getLastAcknowledgedMetadataUsing(),
                    "awaitingMetadata", tracker.isAwaitingMetadataStartConfirmation(),
                    "dirtyUsing", tracker.getDirtyUsing().name(), "slowdown", tracker.getPredictionItemSlowdownFactor(),
                    "slowdownSample", tracker.hasPredictionItemSlowdown(), "spear", tracker.isUsingSpear(),
                    "elapsedUseTicks", tracker.getElapsedUseTicks(), "durationReached", tracker.hasReachedUseDuration(),
                    "usedItem", item(tracker.getUsedItem()), "heldSlot", session.inventory().heldItemSlot,
                    "heldItem", item(session.inventory().inventoryContainer.getHeldItemData()),
                    "ackId", p.getLatencyTracker().currentAcknowledgmentId());
            entry.putAll(fields(details));
            Sink.INSTANCE.offer(entry);
        } catch (RuntimeException ignored) {

        }
    }

    private static final class Sink {
        private static final Path PATH = Path.of(System.getProperty("navro.itemUseLog", "logs/item-use.jsonl"));
        private static final Sink INSTANCE = new Sink();
        private final ArrayBlockingQueue<Map<String, Object>> queue = new ArrayBlockingQueue<>(512);
        private final AtomicLong dropped = new AtomicLong();
        private volatile boolean stopping;

        private Sink() {
            var worker = new Thread(this::run, "navro-item-use-log");
            worker.setDaemon(true);
            worker.start();
            Runtime.getRuntime().addShutdownHook(new Thread(() -> {
                stopping = true;
                try { worker.join(3000); }
                catch (InterruptedException ignored) { Thread.currentThread().interrupt(); }
            }, "navro-item-use-log-close"));
            System.out.println("[Navro] Item-use diagnostics: " + PATH.toAbsolutePath());
        }

        private void offer(Map<String, Object> entry) {
            if (!queue.offer(entry)) dropped.incrementAndGet();
        }

        private void run() {
            BufferedWriter writer = null;
            try {
                Files.createDirectories(PATH.toAbsolutePath().getParent());
                long size = Files.exists(PATH) ? Files.size(PATH) : 0;
                writer = Files.newBufferedWriter(PATH, StandardCharsets.UTF_8,
                        StandardOpenOption.CREATE, StandardOpenOption.APPEND);
                var gson = new Gson();
                while (!stopping || !queue.isEmpty()) {
                    var entry = queue.poll(250, TimeUnit.MILLISECONDS);
                    if (entry == null) { writer.flush(); continue; }
                    long lost = dropped.getAndSet(0);
                    if (lost > 0) entry.put("droppedLogRecords", lost);
                    String line = gson.toJson(entry);
                    long bytes = line.getBytes(StandardCharsets.UTF_8).length + 1L;
                    if (size + bytes > 4L * 1024 * 1024) {
                        writer.close();
                        Files.move(PATH, Path.of(PATH + ".1"), StandardCopyOption.REPLACE_EXISTING);
                        writer = Files.newBufferedWriter(PATH, StandardCharsets.UTF_8,
                                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
                        size = 0;
                    }
                    writer.write(line); writer.newLine(); size += bytes;
                    if (queue.isEmpty()) writer.flush();
                }
            } catch (Exception error) {
                System.err.println("[Navro] Item-use diagnostic output failed: " + error);
            } finally {
                if (writer != null) try { writer.close(); } catch (IOException ignored) { }
            }
        }
    }
}
