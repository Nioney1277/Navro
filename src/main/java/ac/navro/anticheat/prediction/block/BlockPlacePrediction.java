package ac.navro.anticheat.prediction.block;

import ac.navro.anticheat.data.vanilla.GameType;
import ac.navro.anticheat.packets.player.BlockPlacementHandler;
import ac.navro.anticheat.player.PlayerSession;
import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.network.protocol.BedrockProtocolCapabilities;

import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType;
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;


public final class BlockPlacePrediction {
    private static final long TIMEOUT = TimeUnit.SECONDS.toNanos(5);
    private static final int MAX_PENDING = 64;
    private final PlayerSession session;
    private final LongSupplier clock;
    private final Map<Vector3i, Pending> pending = new LinkedHashMap<>();

    private record Pending(long epoch, long revision, long deadline, int slot) {}

    public BlockPlacePrediction(PlayerSession session) {
        this(session, System::nanoTime);
    }

    BlockPlacePrediction(PlayerSession session, LongSupplier clock) {
        this.session = session;
        this.clock = clock;
    }

    public boolean applies(InventoryTransactionPacket packet) {
        return BedrockProtocolCapabilities.usesLegacyBlockPlacePrediction(
                        session.player().protocolVersion())
                && packet.getTransactionType() == InventoryTransactionType.ITEM_USE
                && packet.getActionType() == 0
                && packet.getClientInteractPrediction() == null;
    }


    public boolean handle(InventoryTransactionPacket packet, BlockPlacementHandler context) {
        if (!applies(packet))
            return session.transactionValidator().handleClickBlock(packet, context);
        tick();
        if (!session.canPredictLocalBlockChanges())
            return skipped(packet, "client_state_or_teleport_wait");
        var mode = session.player().gameType();
        if (mode == GameType.SPECTATOR
                || mode == GameType.SURVIVAL_VIEWER
                || mode == GameType.CREATIVE_VIEWER) return skipped(packet, "game_type");
        if (packet.getHotbarSlot() != session.inventory().heldItemSlot) return false;
        var held = session.inventory().inventoryContainer.getHeldItemData();
        if (packet.getItemInHand() == null || !context.validate(held, packet.getItemInHand()))
            return false;
        var position = packet.getBlockPosition();
        int face = packet.getBlockFace();
        var feet = session.player().position();
        if (position == null
                || face < 0
                || face > 5
                || !Float.isFinite(feet.x)
                || !Float.isFinite(feet.y)
                || !Float.isFinite(feet.z)
                || feet.squaredDistanceTo(
                                new Vec3(position.getX(), position.getY(), position.getZ()))
                        > 144F) return false;
        var world = session.world();
        if (position.getY() < world.getMinY() || position.getY() >= world.getHeightY())
            return false;
        if (!world.isSectionKnown(position.getX(), position.getY(), position.getZ()))
            return skipped(packet, "unknown_clicked_section");
        var clicked =
                world.networkBlockState(
                        world.getRawBlockAt(position.getX(), position.getY(), position.getZ(), 0));
        if (clicked == null || clicked.legacyFullId() < 0)
            return skipped(packet, "unknown_clicked_behavior");
        var target = BlockPlacementPhysics.target(position, face, clicked);
        if (target.getY() < world.getMinY() || target.getY() >= world.getHeightY()) return false;
        if (!world.isSectionKnown(target.getX(), target.getY(), target.getZ())
                || session.backendBlocksAt(target) == null)
            return skipped(packet, "unknown_target_section");
        var existing =
                world.networkBlockState(
                        world.getRawBlockAt(target.getX(), target.getY(), target.getZ(), 0));
        if (existing == null || existing.legacyFullId() < 0)
            return skipped(packet, "unknown_target_behavior");
        if (pending.size() >= MAX_PENDING && !pending.containsKey(target))
            return skipped(packet, "pending_limit");
        long before = world.bucketPredictionRevision();
        boolean accepted = session.transactionValidator().handleLegacyClickBlock(packet, context);
        long revision = world.bucketPredictionRevision();
        if (accepted && revision > before && world.markPendingBlockPlacement(target, revision)) {
            pending.put(
                    target,
                    new Pending(
                            world.getBlockBreakEpoch(),
                            revision,
                            clock.getAsLong() + TIMEOUT,
                            packet.getHotbarSlot()));
        }
        var log = session.player().worldDiagnostics();
        if (log != null)
            log.event(
                    "legacy_block_place_validated",
                    ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
                            "position",
                            position.toString(),
                            "target",
                            target.toString(),
                            "accepted",
                            accepted,
                            "revisionBefore",
                            before,
                            "revisionAfter",
                            revision));
        return accepted;
    }

    private boolean skipped(InventoryTransactionPacket packet, String reason) {
        var log = session.player().worldDiagnostics();
        if (log != null)
            log.event(
                    "legacy_block_place_skipped",
                    ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
                            "position",
                            String.valueOf(packet.getBlockPosition()),
                            "reason",
                            reason));
        return true;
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
                    || !world.isPendingBlockPlacement(position, prediction.revision())) {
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
            session.blockPlacementHandler().resyncSlot(prediction.slot());
            session.player().tickSinceBlockResync = 5;
            var log = session.player().worldDiagnostics();
            if (log != null)
                log.event(
                        "legacy_block_place_expired",
                        ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
                                "position",
                                position.toString(),
                                "revision",
                                prediction.revision()));
            iterator.remove();
        }
    }

    public void clear() {
        pending.clear();
    }
}
