package ac.navro.anticheat.prediction.block;

import ac.navro.anticheat.player.PlayerSession;
import ac.navro.anticheat.validator.blockbreak.ServerBreakBlockValidator;
import ac.navro.proxy.network.protocol.BedrockProtocolCapabilities;

import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;


public final class BlockBreakPrediction {
    private static final long TIMEOUT = TimeUnit.SECONDS.toNanos(5);
    private static final int MAX_PENDING = 64;
    private final PlayerSession session;
    private final LongSupplier clock;
    private final ServerBreakBlockValidator validator;
    private final Map<Vector3i, Pending> pending = new LinkedHashMap<>();
    private final Map<Vector3i, Integer> beforeMovement = new LinkedHashMap<>();
    private Map<Vector3i, Integer> transactionBefore;
    private long beforeMovementFrame = Long.MIN_VALUE, beforeMovementEpoch = Long.MIN_VALUE;

    private record Pending(long epoch, long revision, long deadline) {}

    public BlockBreakPrediction(PlayerSession session) {
        this(session, System::nanoTime);
    }

    BlockBreakPrediction(PlayerSession session, LongSupplier clock) {
        this.session = session;
        this.clock = clock;
        validator =
                new ServerBreakBlockValidator(
                        new ServerBreakBlockValidator.Context() {
                            public ac.navro.anticheat.compensated.world.CompensatedWorld world() {
                                return session.world();
                            }

                            public ac.navro.anticheat.util.math.Vec3 position() {
                                return session.player().position();
                            }

                            public ac.navro.anticheat.data.vanilla.GameType gameType() {
                                return session.player().gameType();
                            }

                            public String name() {
                                return session.player().getName();
                            }

                            public void restoreCorrectBlock(Vector3i position) {
                                session.restoreCorrectBlock(position);
                            }

                            public boolean canPredictTransactionBreak(Vector3i position) {
                                if (session.backendBlocksAt(position) == null) return false;
                                if (transactionBefore != null)
                                    transactionBefore.putIfAbsent(
                                            position,
                                            session.world()
                                                    .getRawBlockAt(
                                                            position.getX(),
                                                            position.getY(),
                                                            position.getZ(),
                                                            0));
                                return true;
                            }
                        });
    }

    public boolean handle(InventoryTransactionPacket packet) {
        if (!BedrockProtocolCapabilities.usesTransactionBlockBreakPrediction(
                session.player().protocolVersion())) return true;
        String skipped =
                !session.detectionEnabled()
                        ? "detection_disabled"
                        : session.player().isExempted()
                                ? "exempt"
                                : !session.spawned()
                                        ? "not_spawned"
                                        : session.player().inLoadingScreen
                                                ? "loading"
                                                : !session.canPredictLegacyBlockChanges()
                                                        ? "client_state_or_teleport_wait"
                                                        : null;
        if (skipped != null) {
            var log = session.player().worldDiagnostics();
            if (log != null)
                log.event(
                        "legacy_block_break_skipped",
                        ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
                                "position",
                                String.valueOf(packet.getBlockPosition()),
                                "reason",
                                skipped));
            return true;
        }
        tick();
        var position = packet.getBlockPosition();
        if (packet.getActionType() != 2 || position == null) return false;
        if (pending.size() > MAX_PENDING - 2 && !pending.containsKey(position)) {
            session.restoreCorrectBlock(position);
            return false;
        }
        long before = session.world().bucketPredictionRevision();
        if (beforeMovementFrame != session.player().simulationFrame()
                || beforeMovementEpoch != session.world().getBlockBreakEpoch())
            beforeMovement.clear();
        beforeMovementFrame = session.player().simulationFrame();
        beforeMovementEpoch = session.world().getBlockBreakEpoch();
        transactionBefore = new LinkedHashMap<>();
        boolean accepted;
        try {
            accepted =
                    validator.handleTransactionBreak(
                            position,
                            predicted -> {
                                var world = session.world();
                                pending.put(
                                        predicted,
                                        new Pending(
                                                world.getBlockBreakEpoch(),
                                                world.bucketPredictionRevision(),
                                                clock.getAsLong() + TIMEOUT));
                                Integer original = transactionBefore.get(predicted);
                                if (original != null && beforeMovement.size() < MAX_PENDING)
                                    beforeMovement.putIfAbsent(predicted, original);
                            });
        } finally {
            transactionBefore = null;
        }
        var log = session.player().worldDiagnostics();
        if (log != null)
            log.event(
                    "legacy_block_break_validated",
                    ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
                            "position",
                            position.toString(),
                            "accepted",
                            accepted,
                            "revisionBefore",
                            before,
                            "revisionAfter",
                            session.world().bucketPredictionRevision()));
        return accepted;
    }

    public void tick() {
        var world = session.world();
        long now = clock.getAsLong();
        var iterator = pending.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var position = entry.getKey();
            var prediction = entry.getValue();
            if (prediction.epoch() != world.getBlockBreakEpoch()
                    || !world.isPendingBlockBreak(position, prediction.revision())) {
                iterator.remove();
                continue;
            }
            if (now - prediction.deadline() < 0) continue;
            var blocks = session.backendBlocksAt(position);
            if (blocks == null) continue;


            world.predictBucketNetworkBlock(
                    position.getX(), position.getY(), position.getZ(), 0, blocks.layerZero());
            world.predictBucketNetworkBlock(
                    position.getX(), position.getY(), position.getZ(), 1, blocks.layerOne());
            session.restoreCorrectBlock(position);
            session.player().tickSinceBlockResync = 5;
            var log = session.player().worldDiagnostics();
            if (log != null)
                log.event(
                        "legacy_block_break_expired",
                        ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
                                "position",
                                position.toString(),
                                "revision",
                                prediction.revision()));
            iterator.remove();
        }
    }


    public Map<Vector3i, Integer> terrainBeforeMovement(long inputFrame) {
        if (beforeMovementEpoch != session.world().getBlockBreakEpoch()
                || inputFrame != beforeMovementFrame + 1) {
            beforeMovement.clear();
            return Map.of();
        }
        return Map.copyOf(beforeMovement);
    }

    public void clear() {
        pending.clear();
        beforeMovement.clear();
        beforeMovementFrame = Long.MIN_VALUE;
    }
}
