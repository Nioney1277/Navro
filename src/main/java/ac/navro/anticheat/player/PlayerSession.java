package ac.navro.anticheat.player;

import ac.navro.anticheat.ack.PacketAcknowledgment;
import ac.navro.anticheat.collision.ProtocolCollisionWorld;
import ac.navro.anticheat.collision.ProtocolEntityTolerance;
import ac.navro.anticheat.compensated.CompensatedInventory;
import ac.navro.anticheat.compensated.cache.entity.EntityCache;
import ac.navro.anticheat.compensated.world.CompensatedWorld;
import ac.navro.anticheat.data.input.PacketVector3;
import ac.navro.anticheat.packets.player.BlockPlacementHandler;
import ac.navro.anticheat.packets.player.PlayerInventoryPackets;
import ac.navro.anticheat.player.data.PlayerTickState;
import ac.navro.anticheat.prediction.PredictionReplay;
import ac.navro.anticheat.prediction.data.MotionSeed;
import ac.navro.anticheat.prediction.fluid.FluidStateTracker;
import ac.navro.anticheat.teleport.ProtocolTeleportMotion;
import ac.navro.anticheat.util.diagnostics.PacketAnomaly;
import ac.navro.anticheat.util.diagnostics.PacketTrace;
import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.network.protocol.BackendProtocolProfile;

import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.packet.AddEntityPacket;
import org.cloudburstmc.protocol.bedrock.packet.AddPlayerPacket;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.ChangeDimensionPacket;
import org.cloudburstmc.protocol.bedrock.packet.CorrectPlayerMovePredictionPacket;
import org.cloudburstmc.protocol.bedrock.packet.InteractPacket;
import org.cloudburstmc.protocol.bedrock.packet.InventoryContentPacket;
import org.cloudburstmc.protocol.bedrock.packet.InventorySlotPacket;
import org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket;
import org.cloudburstmc.protocol.bedrock.packet.ItemStackRequestPacket;
import org.cloudburstmc.protocol.bedrock.packet.LevelChunkPacket;
import org.cloudburstmc.protocol.bedrock.packet.MobEffectPacket;
import org.cloudburstmc.protocol.bedrock.packet.MovePlayerPacket;
import org.cloudburstmc.protocol.bedrock.packet.MovementEffectPacket;
import org.cloudburstmc.protocol.bedrock.packet.NetworkStackLatencyPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityDataPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityLinkPacket;
import org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket;
import org.cloudburstmc.protocol.bedrock.packet.StartGamePacket;
import org.cloudburstmc.protocol.bedrock.packet.SubChunkPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateAttributesPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateBlockPacket;
import org.cloudburstmc.protocol.bedrock.packet.UpdateSubChunkBlocksPacket;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;


public final class PlayerSession {
    private ac.navro.anticheat.packets.input.legacy.LegacyMovePlayerPackets legacyMovePlayerPackets;

    private ac.navro.anticheat.packets.input.legacy.LegacyMovePlayerPackets
            legacyMovePlayerPackets() {
        if (legacyMovePlayerPackets == null)
            legacyMovePlayerPackets =
                    new ac.navro.anticheat.packets.input.legacy.LegacyMovePlayerPackets(this);
        return legacyMovePlayerPackets;
    }

    private final ac.navro.proxy.network.protocol.BackendType backendType;

    public PlayerSession() {
        this(ac.navro.proxy.network.protocol.BackendType.NAVRO);
    }

    public PlayerSession(ac.navro.proxy.network.protocol.BackendType backendType) {
        this.backendType = java.util.Objects.requireNonNull(backendType);
        player.setNativeServerTickAvailable(world::hasNativeServerTick);
        player.getLatencyTracker().configureVehicleAcknowledgments(player, entities::get);
        player.setEstimatedEntityStateRelevant(
                (runtime, target) -> {
                    var actor = entities.get(runtime);
                    if (actor == null
                            || actor.getCurrent() == null
                            || actor.dimension() != world.dimension()) return false;
                    var current = actor.getCurrent();
                    var uncertain =
                            current.getBoundingBox()
                                    .union(current.calculateBoundingBox(actor.getServerPosition()));
                    if (target != null)
                        uncertain = uncertain.union(current.calculateBoundingBox(new Vec3(target)));


                    return player.boundingBox().expand(4).intersects(uncertain);
                });
        player.setNativeSprintSynchronization(
                backendType == ac.navro.proxy.network.protocol.BackendType.BDS);
        player.getCheckHolder()
                .put(
                        ac.navro.anticheat.check.impl.elytra.ElytraA.class,
                        new ac.navro.anticheat.check.impl.elytra.ElytraA(this));
        world.setCollisionActor(
                () ->
                        new ac.navro.anticheat.collision.BedrockCollision.Actor(
                                player.boundingBox().minY,
                                authInputPackets == null
                                        ? 0
                                        : authInputPackets.simulation().fallDistance,
                                player.inputData()
                                                .contains(
                                                        org.cloudburstmc.protocol.bedrock.data
                                                                .PlayerAuthInputData.SNEAKING)
                                        || player.inputData()
                                                .contains(
                                                        org.cloudburstmc.protocol.bedrock.data
                                                                .PlayerAuthInputData.DESCEND),
                                player.hasFlag(71),
                                hasLeatherBoots()));
    }

    private boolean hasLeatherBoots() {
        var boots = inventory.armorContainer.get(3).getData();
        int protocol =
                player.protocolVersion() > 0 ? player.protocolVersion() : world.protocolVersion();
        return boots != null
                && !boots.isNull()
                && protocol > 0
                && ac.navro.anticheat.data.inventory.NativePredictionItems.resolve(protocol, boots)
                                .nativeId()
                        == 301;
    }

    private long lastInputTick = -1;
    private boolean spawned;
    private Vec3 pendingStartGamePosition;
    private boolean awaitingBackendSpawnPosition;
    private long backendSpawnRevision;

    public ac.navro.proxy.network.protocol.BackendType backendType() {
        return backendType;
    }

    public boolean awaitingBackendSpawnPosition() {
        return awaitingBackendSpawnPosition;
    }

    private long lastCorrectionTick = -1;
    private long lastVelocityEntityId = -1;
    private Vector3f clientPosition;
    private Vector3f serverPosition;
    private Vector3f serverVelocity;
    private long packetsFromClient;
    private long packetsFromBackend;
    private long clientInputPackets;
    private long backendCorrectionPackets;
    private long backendAckPackets;
    private long backendChunkPackets;
    private long backendBlockUpdatePackets;
    private long backendInventoryPackets;
    private final Map<Long, Vector3f> entityPositions = new HashMap<>();
    private final Map<Long, Vector3f> entityMotions = new HashMap<>();
    private final Map<String, Integer> packetCounts = new HashMap<>();
    private final Map<Long, EntityCache> entities = new HashMap<>();
    private final Map<Long, Long> uniqueIdToRuntimeId = new HashMap<>();
    private final NavroPlayer player = new NavroPlayer();
    private final ac.navro.anticheat.packets.player.InventoryInteractionPackets
            inventoryInteractions =
                    new ac.navro.anticheat.packets.player.InventoryInteractionPackets(player);
    private final ac.navro.anticheat.packets.input.teleport.TeleportHandler teleportHandler =
            new ac.navro.anticheat.packets.input.teleport.TeleportHandler(this);
    private final CompensatedWorld world = new CompensatedWorld(player.collisionPhysics);
    private final ac.navro.anticheat.compensated.world.ServerBlockCache backendBlocks =
            new ac.navro.anticheat.compensated.world.ServerBlockCache();
    private final ac.navro.anticheat.compensated.inventory.ServerInventoryCache backendInventories =
            new ac.navro.anticheat.compensated.inventory.ServerInventoryCache();

    public ac.navro.anticheat.compensated.inventory.ServerInventoryCache backendInventories() {
        return backendInventories;
    }

    private final ac.navro.anticheat.compensated.inventory.InventoryResponseSync
            inventoryResponseSync =
                    new ac.navro.anticheat.compensated.inventory.InventoryResponseSync(this);

    public ac.navro.anticheat.compensated.inventory.InventoryResponseSync inventoryResponseSync() {
        return inventoryResponseSync;
    }

    public ac.navro.anticheat.compensated.world.ServerBlockCache.Blocks backendBlocksAt(
            Vector3i position) {
        return acknowledgedTerrainGeneration == backendBlocks.generation()
                ? backendBlocks.at(position)
                : null;
    }

    private BlockPlacementHandler blockPlacementHandler;

    public BlockPlacementHandler blockPlacementHandler() {
        if (blockPlacementHandler == null) blockPlacementHandler = new BlockPlacementHandler(this);
        return blockPlacementHandler;
    }

    private ac.navro.anticheat.prediction.block.BlockBreakPrediction blockBreakPrediction;

    public ac.navro.anticheat.prediction.block.BlockBreakPrediction blockBreakPrediction() {
        if (blockBreakPrediction == null)
            blockBreakPrediction =
                    new ac.navro.anticheat.prediction.block.BlockBreakPrediction(this);
        return blockBreakPrediction;
    }

    private ac.navro.anticheat.prediction.block.BlockPlacePrediction blockPlacePrediction;

    public ac.navro.anticheat.prediction.block.BlockPlacePrediction blockPlacePrediction() {
        if (blockPlacePrediction == null)
            blockPlacePrediction =
                    new ac.navro.anticheat.prediction.block.BlockPlacePrediction(this);
        return blockPlacePrediction;
    }

    public void placementTick() {
        if (blockPlacementHandler != null) blockPlacementHandler.tick();
        if (blockBreakPrediction != null) blockBreakPrediction.tick();
        if (blockPlacePrediction != null) blockPlacePrediction.tick();
        if (vehicleHardSetback != null) vehicleHardSetback.tick();
    }

    public void closePlacement() {
        if (blockPlacementHandler != null) blockPlacementHandler.close();
    }

    public void closeBackendWorld() {
        if (blockBreakPrediction != null) blockBreakPrediction.clear();
        if (blockPlacePrediction != null) blockPlacePrediction.clear();
        if (vehicleHardSetback != null) vehicleHardSetback.clear();
        if (blockPlacementHandler != null) blockPlacementHandler.close();
        backendSync.reset();
        configuredRuntimePalette = null;
        serverChunkPackets.resetPalette();
        world.clear();
        backendBlocks.clear();
    }

    public void onClientPacketForwarded(BedrockPacket packet) {
        boolean inventoryAction =
                packet instanceof ItemStackRequestPacket
                        || packet instanceof InventoryTransactionPacket
                        || packet instanceof PlayerAuthInputPacket input
                                && (input.getItemStackRequest() != null
                                        || input.getItemUseTransaction() != null);
        if (!inventoryAction) return;

        backendInventories.markAllPending();

        int hotbarSlot = -1;
        if (packet instanceof InventoryTransactionPacket transaction) {
            hotbarSlot = transaction.getHotbarSlot();
        } else if (packet instanceof PlayerAuthInputPacket input
                && input.getItemUseTransaction() != null) {
            hotbarSlot = input.getItemUseTransaction().getHotbarSlot();
        }
        if (hotbarSlot >= 0 && hotbarSlot <= 8) backendInventories.markPending(0, hotbarSlot);
    }

    public void onProxyInventoryCorrection(
            org.cloudburstmc.protocol.bedrock.packet.InventoryContentPacket packet) {
        PlayerInventoryPackets.onPacketSend(player, inventory, packet);
    }

    private long acknowledgedTerrainGeneration;
    private java.util.function.BiConsumer<
                    Vector3i, ac.navro.anticheat.compensated.world.ServerBlockCache.Blocks>
            blockCorrectionTransport = (position, blocks) -> {};

    public void setBlockCorrectionTransport(
            java.util.function.BiConsumer<
                            Vector3i, ac.navro.anticheat.compensated.world.ServerBlockCache.Blocks>
                    transport) {
        blockCorrectionTransport = java.util.Objects.requireNonNull(transport);
    }

    public void restoreCorrectBlock(Vector3i position) {
        var blocks =
                acknowledgedTerrainGeneration == backendBlocks.generation()
                        ? backendBlocks.at(position)
                        : null;
        var log = player.worldDiagnostics();
        if (log != null)
            log.event(
                    "block_break_correction",
                    ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
                            "position",
                            position.toString(),
                            "sourceKnown",
                            blocks != null,
                            "layerZero",
                            blocks == null ? null : blocks.layerZero(),
                            "layerOne",
                            blocks == null ? null : blocks.layerOne()));
        if (blocks != null) blockCorrectionTransport.accept(position, blocks);
    }

    private final ac.navro.anticheat.packets.server.ServerChunkPackets serverChunkPackets =
            new ac.navro.anticheat.packets.server.ServerChunkPackets(player, world);
    private final ac.navro.anticheat.packets.server.ServerEntityPackets serverEntityPackets =
            new ac.navro.anticheat.packets.server.ServerEntityPackets(
                    player, world, entities, uniqueIdToRuntimeId);
    private final ac.navro.anticheat.packets.server.ServerRewindPackets serverRewindPackets =
            new ac.navro.anticheat.packets.server.ServerRewindPackets();

    public void onBackendPacketQueued(BedrockPacket packet) {
        serverEntityPackets.afterSend(packet);
    }

    private final ac.navro.proxy.network.backend.BackendStateSync backendSync =
            new ac.navro.proxy.network.backend.BackendStateSync(this);
    private java.util.function.Consumer<BedrockPacket> backendSyncTransport = packet -> {};

    public void setBackendSyncTransport(java.util.function.Consumer<BedrockPacket> send) {
        backendSyncTransport = java.util.Objects.requireNonNull(send);
    }

    public ac.navro.proxy.network.backend.BackendStateSync backendSync() {
        return backendSync;
    }

    public boolean consumeBackendSync(BedrockPacket packet) {
        return backendSync.receive(packet);
    }

    public boolean isPocketMineBackend() {
        return backendSync.isPocketMine()
                || backendProfile != null
                        && backendProfile.serverEngine() != null
                        && backendProfile
                                .serverEngine()
                                .toLowerCase(java.util.Locale.ROOT)
                                .contains("pocketmine");
    }

    public boolean hasBackendCommands() {
        return backendSync.hasBackendCommands() || isPocketMineBackend();
    }

    public ac.navro.anticheat.config.CommandSource commandSource() {
        return commandSource;
    }

    public boolean proxyCommands() {
        return commandSource == ac.navro.anticheat.config.CommandSource.PROXY;
    }

    public void sendBackendSync(BedrockPacket packet) {
        if (packet instanceof org.cloudburstmc.protocol.bedrock.packet.ScriptMessagePacket) {
            var codec =
                    ac.navro.proxy.network.protocol.SupportedCodecs.forBackend(
                            player.protocolVersion(), backendType());
            if (codec == null
                    || codec.getPacketDefinition(
                                    org.cloudburstmc.protocol.bedrock.packet.ScriptMessagePacket
                                            .class)
                            == null) return;
        }
        backendSyncTransport.accept(packet);
    }

    public void bridgeCommand(
            String action, String target, java.util.function.Consumer<String> reply) {
        if (commandRuntime != null) commandRuntime.bridgeCommand(this, action, target, reply);
    }

    public void forwardBackendAlert(String message) {
        var packet = backendSync.alert(message);
        if (packet != null) sendBackendSync(packet);
    }

    private final CompensatedInventory inventory = new CompensatedInventory(player);
    private final ac.navro.anticheat.validator.inventory.ItemTransactionValidator
            transactionValidator =
                    new ac.navro.anticheat.validator.inventory.ItemTransactionValidator(
                            player, inventory);

    public ac.navro.anticheat.validator.inventory.ItemTransactionValidator transactionValidator() {
        return transactionValidator;
    }

    public boolean hasElytraEquipped() {
        var chest = inventory.armorContainer.get(1).getData();
        return chest != null
                && !chest.isNull()
                && ac.navro.anticheat.data.inventory.NativePredictionItems.resolve(
                                        player.protocolVersion(), chest)
                                .nativeId()
                        == 444;
    }

    private java.util.function.Consumer<BedrockPacket> clientStateCorrection = packet -> {};

    public void setClientStateCorrectionTransport(
            java.util.function.Consumer<BedrockPacket> transport) {
        clientStateCorrection = java.util.Objects.requireNonNull(transport);
    }

    private void rejectInventoryInteraction(BedrockPacket packet) {
        var response = new org.cloudburstmc.protocol.bedrock.packet.ItemStackResponsePacket();
        if (packet instanceof ItemStackRequestPacket requests) {
            for (var request : requests.getRequests()) rejectInventoryRequest(response, request);
        } else if (packet instanceof PlayerAuthInputPacket input) {
            rejectInventoryRequest(response, input.getItemStackRequest());
        }
        if (!response.getEntries().isEmpty()) clientStateCorrection.accept(response);

        var containers = new java.util.LinkedHashSet<Integer>(List.of(0, 119, 120, 124));
        if (inventory.openContainer != null)
            containers.add(Byte.toUnsignedInt(inventory.openContainer.getId()));
        for (int id : containers) {
            var content = backendInventories.fullPacket(id);
            if (content != null) clientStateCorrection.accept(content);
        }
    }

    private static void rejectInventoryRequest(
            org.cloudburstmc.protocol.bedrock.packet.ItemStackResponsePacket response,
            org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.request.ItemStackRequest
                    request) {
        if (request != null)
            response.getEntries()
                    .add(
                            new org.cloudburstmc.protocol.bedrock.data.inventory.itemstack.response
                                    .ItemStackResponse(
                                    org.cloudburstmc.protocol.bedrock.data.inventory.itemstack
                                            .response.ItemStackResponseStatus.ERROR,
                                    request.getRequestId(),
                                    List.of()));
    }

    public void resyncGliding() {
        var metadata = new SetEntityDataPacket();
        metadata.setRuntimeEntityId(player.runtimeId());
        ac.navro.anticheat.util.EntityMetadataUtil.writeFlags(
                metadata.getMetadata(), player.trackedFlags().cloneFlags());
        metadata.getMetadata()
                .setFlag(org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag.GLIDING, false);
        clientStateCorrection.accept(metadata);

        var armor = backendInventories.fullPacket(120);
        if (armor != null) {
            onProxyInventoryCorrection(armor);
            clientStateCorrection.accept(armor);
        }
    }

    private final FluidStateTracker fluidState = new FluidStateTracker();
    private BackendProtocolProfile backendProfile;
    private final ac.navro.anticheat.util.diagnostics.PacketJournal packetJournal =
            new ac.navro.anticheat.util.diagnostics.PacketJournal();
    private final Deque<PlayerTickState> tickSnapshots = new ArrayDeque<>();
    private final Deque<MotionSeed> motionSeeds = new ArrayDeque<>();
    private java.util.function.Function<MovePlayerPacket, Boolean> teleportTransport =
            packet -> false;
    private final ac.navro.anticheat.teleport.TeleportUtil teleports =
            new ac.navro.anticheat.teleport.TeleportUtil(
                    new ac.navro.anticheat.teleport.TeleportUtil.Context() {
                        public long runtimeEntityId() {
                            return player.runtimeId();
                        }

                        public Vec3 rotation() {
                            var r = player.rawInputRotation();
                            return r == null ? Vec3.ZERO : new Vec3(r.x(), r.y(), r.z());
                        }

                        public boolean sendPacket(MovePlayerPacket packet) {
                            return teleportTransport.apply(packet);
                        }

                        public void movementEvent(String name, Object... values) {
                            var log = player.worldDiagnostics();
                            if (log != null)
                                log.event(
                                        name,
                                        ac.navro.anticheat.util.diagnostics
                                                .WorldCollisionDiagnostics.fields(values));
                        }

                        public void swimStage(String name, Object... values) {}

                        public void itemUseStage(String name, Object... values) {}
                    });

    public ac.navro.anticheat.teleport.TeleportUtil teleports() {
        return teleports;
    }

    public void setTeleportTransport(
            java.util.function.Function<MovePlayerPacket, Boolean> transport) {
        teleportTransport = java.util.Objects.requireNonNull(transport);
    }

    public boolean sendVehicleExitPlacement(Vec3 feet) {
        if (!resetVehiclePassengerVelocity()) return false;
        var packet = new MovePlayerPacket();
        packet.setRuntimeEntityId(player.runtimeId());
        packet.setMode(MovePlayerPacket.Mode.TELEPORT);
        packet.setPosition(feet.up(1.62001F).toVector3f());
        var look = player.rawInputRotation();
        packet.setRotation(
                look == null
                        ? org.cloudburstmc.math.vector.Vector3f.ZERO
                        : org.cloudburstmc.math.vector.Vector3f.from(look.x(), look.y(), look.z()));
        packet.setOnGround(false);
        packet.setTeleportationCause(MovePlayerPacket.TeleportationCause.UNKNOWN);
        return teleportTransport.apply(packet);
    }

    public boolean resetVehiclePassengerVelocity() {
        var motion = new SetEntityMotionPacket();
        motion.setRuntimeEntityId(player.runtimeId());
        motion.setMotion(org.cloudburstmc.math.vector.Vector3f.ZERO);
        motion.setTick(0);
        return predictionMotionTransport.apply(motion);
    }

    public ac.navro.anticheat.teleport.data.TeleportData onProxyTeleport(MovePlayerPacket packet) {
        var data = queueMovementTeleport(packet, false);
        recordEvent(PacketTrace.Direction.PROXY, packet);
        packetCounts.merge("proxy:MovePlayerPacket", 1, Integer::sum);
        return data;
    }

    private ac.navro.anticheat.teleport.data.TeleportData queueMovementTeleport(
            MovePlayerPacket packet, boolean fromBackend) {
        if (packet.getRuntimeEntityId() != player.runtimeId()
                || packet.getMode() == MovePlayerPacket.Mode.HEAD_ROTATION) return null;
        if (packet.getMode() == null) packet.setMode(MovePlayerPacket.Mode.NORMAL);
        if (packet.getTeleportationCause() == null)
            packet.setTeleportationCause(MovePlayerPacket.TeleportationCause.UNKNOWN);
        var p = packet.getPosition();
        ac.navro.anticheat.teleport.data.TeleportData data = predictionResetPackets.remove(packet);
        if (data == null) {
            if (authInputPackets != null) authInputPackets.velocityPackets().clearExternalMotion();
            data =
                    new ac.navro.anticheat.teleport.data.TeleportData(
                            new Vec3(p), packet.isOnGround(), packet.getMode().ordinal());
        }
        var queued = data;
        if (data.getClass() == ac.navro.anticheat.teleport.data.TeleportData.class
                && packet.getMode() == MovePlayerPacket.Mode.RESPAWN)
            data.precedingPoseMetadataRevision(player.latestPoseMetadataRevision());
        if (fromBackend
                && detectionEnabled
                && (player.vehicleData != null || vehicleTransitions().awaitingPlacement())) {

            vehicleTransitions().teleport(queued);
            player.queueAcknowledgment(packet, queued::accept);
            return queued;
        }
        boolean backendTeleport = fromBackend && packet.getMode() == MovePlayerPacket.Mode.TELEPORT;
        teleports.queue(
                queued,
                accept ->
                        player.queueAcknowledgment(
                                packet,
                                () -> {
                                    accept.run();
                                    if (backendTeleport) teleports.supersedeHardCorrection(queued);
                                }));
        return data;
    }

    private final Deque<ProtocolTeleportMotion> teleportMotionSeeds = new ArrayDeque<>();
    private boolean enforceBoatStep;
    private ProtocolEntityTolerance.Tolerance entityTolerance =
            new ProtocolEntityTolerance.Tolerance(false, false, 0, 0, 0);

    public void setProtocolVersion(int protocolVersion) {
        world.setProtocolVersion(protocolVersion);
        backendBlocks.setProtocolVersion(protocolVersion);
    }

    private ac.navro.anticheat.data.block.NetworkBlockStateRegistry.RuntimePalette
            configuredRuntimePalette;

    public void setRuntimeBlockPalette(
            ac.navro.anticheat.data.block.NetworkBlockStateRegistry.RuntimePalette palette) {
        configuredRuntimePalette = palette;
        world.setRuntimeBlockPalette(palette);
        backendBlocks.setRuntimeBlockPalette(palette);
    }

    private ac.navro.anticheat.prediction.vehicle.VehicleTransitions vehicleTransitions;

    public ac.navro.anticheat.prediction.vehicle.VehicleTransitions vehicleTransitions() {
        if (vehicleTransitions == null)
            vehicleTransitions = new ac.navro.anticheat.prediction.vehicle.VehicleTransitions(this);
        return vehicleTransitions;
    }

    private boolean detectionEnabled;
    private ac.navro.anticheat.packets.input.AuthInputPackets authInputPackets;

    public ac.navro.anticheat.packets.input.AuthInputPackets authInputPackets() {
        if (authInputPackets == null) {
            authInputPackets = new ac.navro.anticheat.packets.input.AuthInputPackets(this);
            applyCheckConfig();
        }
        return authInputPackets;
    }

    public boolean spawned() {
        return spawned;
    }

    private java.util.function.Consumer<Runnable> bdsCorrectionAcknowledgmentDispatcher =
            Runnable::run;

    public void setBdsCorrectionAcknowledgmentDispatcher(
            java.util.function.Consumer<Runnable> dispatcher) {
        if (backendType != ac.navro.proxy.network.protocol.BackendType.BDS)
            throw new IllegalStateException("Correction batch deferral belongs only to BDS");
        bdsCorrectionAcknowledgmentDispatcher = java.util.Objects.requireNonNull(dispatcher);
    }

    private ac.navro.proxy.command.CommandRuntime commandRuntime;
    private ac.navro.anticheat.config.CommandSource commandSource =
            ac.navro.anticheat.config.CommandSource.PROXY;

    public void setCommandRuntime(ac.navro.proxy.command.CommandRuntime runtime) {
        commandRuntime = runtime;
        commandSource = runtime.commandSource();
        player.setCheckConfiguration(runtime::punishmentConfig);
        player.setViolationSink(event -> runtime.violation(this, event));
    }

    public String configuredMessage(String key, java.util.Map<String, ?> values) {
        return commandRuntime == null
                ? ac.navro.anticheat.config.MessageConfig.defaults("&aNavro &7>&r ")
                        .format(key, values)
                : commandRuntime.message(key, values);
    }

    private final PlayerDebugSubscriptions debug = new PlayerDebugSubscriptions();

    public boolean toggleDebugSubscriber(
            boolean second, java.util.UUID id, java.util.function.Consumer<String> recipient) {
        return debug.toggle(second, id, recipient);
    }

    public void removeDebugSubscriber(java.util.UUID id) {
        debug.remove(id);
    }

    public void setDebugSubscriber(boolean second, java.util.UUID id, java.util.function.Consumer<String> recipient) {
        debug.set(second, id, recipient);
    }

    public void clearDebugSubscriptions() {
        debug.clear();
    }

    public boolean hasDebugSubscribers() {
        return debug.hasSubscribers();
    }

    public void sendDebug(boolean second, String message) {
        debug.send(second, message);
    }

    public String commandPrefix() {
        return commandRuntime == null
                ? "§aNavro §7>§r "
                : commandRuntime.config().formattedPrefix();
    }

    public void applyCheckConfig() {
        if (commandRuntime == null) return;
        var config = commandRuntime.config();
        smoothSetback = config.smoothSetback();
        player.setMaxBalanceAdvantageMs(config.maxBalanceAdvantage());
        if (authInputPackets != null) {
            var context = authInputPackets.simulation();
            context.maxOffset = config.acceptanceThreshold();
            context.alertThreshold = config.alertThreshold();
        }
    }

    public int rewindHistorySize() {
        return commandRuntime == null ? 20 : commandRuntime.config().rewindHistory();
    }

    public long maxLatencyWait() {
        return commandRuntime == null ? 15000 : commandRuntime.config().maxLatencyWait();
    }

    private boolean smoothSetback;

    public void setSmoothSetback(boolean enabled) {
        smoothSetback = enabled;
    }

    public boolean smoothSetback() {
        return smoothSetback;
    }

    public boolean supportsPredictionCorrection() {
        if (player.deferClientStateChecks()) return false;
        return ac.navro.proxy.network.protocol.BedrockProtocolCapabilities.hasPredictionCorrection(
                player.protocolVersion());
    }

    private final ac.navro.proxy.network.ForwardingLatency forwardingLatency =
            new ac.navro.proxy.network.ForwardingLatency();

    public ac.navro.proxy.network.ForwardingLatency forwardingLatency() {
        return forwardingLatency;
    }

    private java.util.function.Function<CorrectPlayerMovePredictionPacket, Boolean>
            softCorrectionTransport = packet -> false;

    public void setSoftCorrectionTransport(
            java.util.function.Function<CorrectPlayerMovePredictionPacket, Boolean> transport) {
        softCorrectionTransport = java.util.Objects.requireNonNull(transport);
    }

    public ac.navro.anticheat.ack.types.MovementCorrectionAck onProxyPredictionCorrection(
            CorrectPlayerMovePredictionPacket packet) {
        teleports.syncBlocks(world, player.position(), player.tick(), this::restoreCorrectBlock);
        serverRewindPackets.syncCorrection(player, packet.getTick(), clientStateCorrection);
        var acknowledgment = teleports.addPendingCorrection(packet.getTick());
        player.queueAcknowledgment(
                packet,
                () -> {
                    if (!teleports.removePendingCorrection(acknowledgment)) return;
                    var diagnostics = player.worldDiagnostics();
                    if (diagnostics != null)
                        diagnostics.event(
                                "proxy_prediction_correction_acknowledged",
                                ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics
                                        .fields(
                                                "sourceTick",
                                                acknowledgment.tick(),
                                                "ackId",
                                                player.getLatencyTracker()
                                                        .currentAcknowledgmentId(),
                                                "backendType",
                                                backendType.name()));
                });
        recordEvent(PacketTrace.Direction.PROXY, packet);
        packetCounts.merge("proxy:CorrectPlayerMovePredictionPacket", 1, Integer::sum);
        return acknowledgment;
    }

    public boolean correctVehicle(Vec3 position, Vec3 velocity, float yaw, boolean ground) {
        return correctVehicle(position, velocity, yaw, ground, null);
    }

    public boolean correctVehicle(
            Vec3 position, Vec3 velocity, float yaw, boolean ground, Float angularVelocity) {
        return correctVehicle(position, velocity, yaw, ground, angularVelocity, true);
    }

    public boolean synchronizeVehicleMount(
            Vec3 position, Vec3 velocity, float yaw, boolean ground, Float angularVelocity) {
        return correctVehicle(position, velocity, yaw, ground, angularVelocity, false);
    }

    private boolean correctVehicle(
            Vec3 position,
            Vec3 velocity,
            float yaw,
            boolean ground,
            Float angularVelocity,
            boolean setback) {
        if (player.deferClientStateChecks()) return false;
        if (teleports.isTeleporting()
                || teleports.hasPendingCorrection()
                || player.isMovementExempted()) return false;
        if ((smoothSetback || !setback) && supportsPredictionCorrection()) {
            var packet = new CorrectPlayerMovePredictionPacket();
            packet.setPosition(position.up(playerYOffset()).toVector3f());
            packet.setDelta(velocity.toVector3f());
            packet.setTick(player.simulationFrame());
            packet.setOnGround(ground);
            packet.setVehicleRotation(org.cloudburstmc.math.vector.Vector2f.from(0, yaw));
            packet.setVehicleAngularVelocity(angularVelocity);
            packet.setPredictionType(org.cloudburstmc.protocol.bedrock.data.PredictionType.VEHICLE);
            return softCorrectionTransport.apply(packet);
        }
        return vehicleHardSetback().request(position, yaw, ground);
    }

    public void discardVehicleCorrections() {
        teleports
                .getQueuedTeleports()
                .removeIf(
                        data ->
                                data
                                                instanceof
                                                ac.navro.anticheat.teleport.data.CorrectionResetData
                                                        reset
                                        && reset.vehicle() != null);
        teleports.resetCorrection();
    }

    private java.util.function.Function<List<BedrockPacket>, Boolean>
            vehicleHardCorrectionTransport = packets -> false;

    public void setVehicleHardCorrectionTransport(
            java.util.function.Function<List<BedrockPacket>, Boolean> transport) {
        vehicleHardCorrectionTransport = java.util.Objects.requireNonNull(transport);
    }

    private ac.navro.anticheat.prediction.vehicle.VehicleHardSetback vehicleHardSetback;

    public ac.navro.anticheat.prediction.vehicle.VehicleHardSetback vehicleHardSetback() {
        if (vehicleHardSetback == null)
            vehicleHardSetback = new ac.navro.anticheat.prediction.vehicle.VehicleHardSetback(this);
        return vehicleHardSetback;
    }

    private java.util.function.Function<InteractPacket, Boolean> backendVehicleExit =
            packet -> false;

    public void setBackendVehicleExitTransport(
            java.util.function.Function<InteractPacket, Boolean> transport) {
        backendVehicleExit = java.util.Objects.requireNonNull(transport);
    }

    public boolean requestBackendVehicleExit(long vehicleRuntimeId) {
        var packet = new InteractPacket();
        packet.setAction(InteractPacket.Action.LEAVE_VEHICLE);
        packet.setRuntimeEntityId(vehicleRuntimeId);
        packet.setMousePosition(player.position().toVector3f());
        return backendVehicleExit.apply(packet);
    }

    public boolean sendVehicleHardPackets(List<BedrockPacket> packets) {
        return serverEntityPackets.sendVehicleReset(packets, vehicleHardCorrectionTransport);
    }

    public boolean sendVehicleHardPlacement(MovePlayerPacket packet) {
        var frame =
                new ac.navro.anticheat.teleport.data.RewindHistory(
                        player.tick(),
                        new Vec3(packet.getPosition()),
                        new ac.navro.anticheat.data.input.PredictionData(
                                Vec3.ZERO, Vec3.ZERO, Vec3.ZERO),
                        null,
                        1.62001F,
                        packet.isOnGround());
        predictionResetPackets.put(
                packet, new ac.navro.anticheat.teleport.data.CorrectionResetData(frame));
        try {
            return teleportTransport.apply(packet);
        } finally {
            predictionResetPackets.remove(packet);
        }
    }

    public boolean suppressVehicleMount(BedrockPacket packet) {
        if (vehicleHardSetback == null) return false;
        if (packet instanceof SetEntityLinkPacket link && link.getEntityLink() != null)
            return vehicleHardSetback.suppresses(link.getEntityLink());
        var links =
                packet instanceof AddEntityPacket entity
                        ? entity.getEntityLinks()
                        : packet instanceof AddPlayerPacket player ? player.getEntityLinks() : null;
        if (links != null) links.removeIf(vehicleHardSetback::suppresses);
        return false;
    }

    private PacketVector3 acknowledgedRiderSeat;

    public PacketVector3 acknowledgedRiderSeat() {
        return acknowledgedRiderSeat;
    }

    public float playerYOffset() {
        return playerYOffsetInternal();
    }

    private final java.util.NavigableMap<Long, ac.navro.anticheat.teleport.data.RewindHistory>
            predictionHistory = new java.util.TreeMap<>();
    private final java.util.IdentityHashMap<
                    MovePlayerPacket, ac.navro.anticheat.teleport.data.CorrectionResetData>
            predictionResetPackets = new java.util.IdentityHashMap<>();
    private java.util.function.Function<
                    org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket, Boolean>
            predictionMotionTransport = packet -> false;

    public void setPredictionMotionTransport(
            java.util.function.Function<
                            org.cloudburstmc.protocol.bedrock.packet.SetEntityMotionPacket, Boolean>
                    transport) {
        predictionMotionTransport = java.util.Objects.requireNonNull(transport);
    }

    public void cachePredictionFrame(ac.navro.anticheat.player.PlayerSimulation context) {
        var frame =
                ac.navro.anticheat.teleport.data.RewindHistory.capture(
                        context, context.tick, playerYOffset());
        predictionHistory.put(frame.tick(), frame);
        while (predictionHistory.size() > rewindHistorySize()) predictionHistory.pollFirstEntry();
        teleports.setLastKnowValid(frame.position());
    }

    public void cacheRewindBaseline(long tick, float yOffset) {
        cacheRewindBaseline(tick, yOffset, player.simulationFrame());
    }

    public void cacheRewindBaseline(long tick, float yOffset, long simulationFrame) {
        var frame =
                new ac.navro.anticheat.teleport.data.RewindHistory(
                        tick,
                        player.position().up(yOffset),
                        new ac.navro.anticheat.data.input.PredictionData(
                                Vec3.ZERO.clone(), Vec3.ZERO.clone(), player.velocity().clone()),
                        player.snapshotAabb(),
                        yOffset,
                        player.onGround(),
                        simulationFrame);
        predictionHistory.put(tick, frame);
        teleports.setLastKnowValid(frame.position());
    }

    public void commitRewindBaselines(
            java.util.List<ac.navro.anticheat.teleport.data.RewindHistory> frames) {
        for (var frame : frames) {
            predictionHistory.put(frame.tick(), frame);
            teleports.setLastKnowValid(frame.position());
        }
    }

    public void correctRejectedTimerInput() {
        if (player.disconnectRequested()
                || !spawned
                || awaitingBackendSpawnPosition
                || player.awaitingRespawnHealth()
                || teleports.isTeleporting()
                || teleports.hasPendingCorrection()
                || player.isMovementExempted()
                || predictionHistory.isEmpty()) return;
        var source = predictionHistory.lastEntry();
        rewindPrediction(source.getKey());
        if (player.worldDiagnostics() != null
                && (teleports.isTeleporting() || teleports.hasPendingCorrection()))
            player.worldDiagnostics()
                    .event(
                            "timer_movement_correction",
                            ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
                                    "sourceTick",
                                    source.getKey(),
                                    "clientFrame",
                                    player.simulationFrame(),
                                    "hard",
                                    teleports.isHardTeleporting(),
                                    "target",
                                    source.getValue().position().toVector3f()));
    }

    public void rewindPrediction(long tick) {
        if (player.deferClientStateChecks()) return;
        if (teleports.isTeleporting()
                || teleports.hasPendingCorrection()
                || player.isMovementExempted()) return;
        var frame = predictionHistory.get(tick);
        if (frame == null) return;
        if (player.vehicleData != null) {
            authInputPackets().vehicles().correctCurrent();
            return;
        }
        if (smoothSetback && player.hasClientVelocity() && supportsPredictionCorrection()) {
            teleports.correct(
                    frame,
                    player.vehicleData != null && player.vehicleData.canWeControlThisVehicle,
                    softCorrectionTransport);
            return;
        }
        var prediction = authInputPackets();
        var reset =
                new ac.navro.anticheat.teleport.data.CorrectionResetData(
                        frame,
                        player.flying()
                                ? null
                                : prediction.velocityPackets().setbackVelocity(frame));
        reset.bindExternalMotion(
                prediction.velocityPackets().externalMotionSequence(),
                prediction.simulation().certainVelocity);
        var packet = teleports.hardCorrectionPacket(reset);
        predictionResetPackets.put(packet, reset);
        boolean sent;
        try {
            sent = teleportTransport.apply(packet);
        } finally {
            predictionResetPackets.remove(packet);
        }
        if (sent && reset.setbackVelocity() != null) {
            var motion = new SetEntityMotionPacket();
            motion.setRuntimeEntityId(player.runtimeId());
            motion.setMotion(reset.setbackVelocity().toVector3f());
            motion.setTick(0);
            if (predictionMotionTransport.apply(motion)) {
                prediction.velocityPackets().consumeSetbackExternalMotion(reset);
                reset.motionSent();
            }
        }
    }

    public void setDetectionEnabled(boolean enabled) {
        detectionEnabled = enabled;
        inventory.setNativeItemDecoding(enabled);
        inventory.setItemBlockResolver(world::networkBlockState);
        player.setPredictionInputProcessing(enabled);
        player.getLatencyTracker().setDetectionEnabled(enabled);
    }

    public boolean detectionEnabled() {
        return detectionEnabled;
    }

    public boolean enforceClientState() {
        return detectionEnabled && !player.deferClientStateChecks();
    }


    public boolean canPredictLegacyBlockChanges() {
        return ac.navro.proxy.network.protocol.BedrockProtocolCapabilities
                        .usesTransactionBlockBreakPrediction(player.protocolVersion())
                && canPredictLocalBlockChanges();
    }

    public boolean canPredictLocalBlockChanges() {
        if (!detectionEnabled || player.isExempted() || !spawned || player.inLoadingScreen)
            return false;
        if (!enforceClientState() && !player.usesEstimatedClientState()) return false;


        return !teleports.isTeleporting()
                || player.usesEstimatedClientState() && teleports.hasOnlyPendingHardCorrections();
    }

    private java.util.function.BooleanSupplier exemptionPermission;

    public void setExemptionPermission(java.util.function.BooleanSupplier permission) {
        exemptionPermission = java.util.Objects.requireNonNull(permission);
    }

    private void refreshExemptionPermission() {
        if (detectionEnabled && exemptionPermission != null)
            player.setExempted(exemptionPermission.getAsBoolean());
    }

    public boolean receiveClient(BedrockPacket packet, long maxBalanceAdvantageMs) {
        if (!(packet instanceof PlayerAuthInputPacket))
            return receiveClientInternal(packet, maxBalanceAdvantageMs);


        player.beginClientInputSynchronization();
        try {
            return receiveClientInternal(packet, maxBalanceAdvantageMs);
        } finally {
            player.endClientInputSynchronization();
        }
    }

    private boolean receiveClientInternal(BedrockPacket packet, long maxBalanceAdvantageMs) {
        if (detectionEnabled && ac.navro.anticheat.util.diagnostics.ItemUseDiagnostics.enabled()
                && (packet instanceof InventoryTransactionPacket
                    || packet instanceof org.cloudburstmc.protocol.bedrock.packet.PlayerActionPacket
                    || packet instanceof org.cloudburstmc.protocol.bedrock.packet.MobEquipmentPacket))
            authInputPackets().itemUse().traceClientPacket(packet);
        if (player.disconnectRequested()) return false;
        if (vehicleHardSetback != null && vehicleHardSetback.blocks(packet)) return false;
        if (ac.navro.proxy.network.backend.BackendStateSync.privatePacket(packet)) return false;
        if (detectionEnabled
                && packet instanceof MovePlayerPacket move
                && ac.navro.anticheat.packets.input.legacy.LegacyMovePlayerPackets
                        .supportsObservations(player.protocolVersion())) {
            final long legacyBalanceAdvantageMs = maxBalanceAdvantageMs;
            return legacyMovePlayerPackets()
                    .receive(move, input -> receiveClient(input, legacyBalanceAdvantageMs));
        }
        refreshExemptionPermission();
        applyCheckConfig();
        if (commandRuntime != null)
            maxBalanceAdvantageMs = commandRuntime.config().maxBalanceAdvantage();
        ac.navro.anticheat.packets.PacketEvent event = null;
        if (enforceClientState()
                && !player.isExempted()
                && !(packet instanceof PlayerAuthInputPacket)) {
            event = blockPlacementHandler().begin(packet);
            if (event.isCancelled()) {
                observeRejectedClient(
                        packet, "placementAwaitingData", "Waiting for exact placement facts");
                return blockPlacementHandler().finish(event, false);
            }
        }
        ac.navro.anticheat.packets.other.VehiclePackets.onPacketReceive(this, packet);
        final boolean checked = enforceClientState() && !player.isExempted();
        if (!checked
                && detectionEnabled
                && player.deferClientStateChecks()
                && packet
                        instanceof
                        org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket
                                transaction
                && !player.isExempted()) {


            authInputPackets().itemUse().observeDeferredLegacyUse(transaction);
        }
        if (detectionEnabled
                && !ac.navro.anticheat.packets.other.PacketCheckRunner.onPacketReceived(
                        this, packet, maxBalanceAdvantageMs)) {
            if (packet instanceof PlayerAuthInputPacket input) {
                if (teleportHandler.processRejectedInput(input)) player.finishInput();
                else
                    ac.navro.anticheat.packets.input.PostAuthInputPackets.onPacket(
                            this, input, true);
            }
            return event == null ? false : blockPlacementHandler().finish(event, false);
        }
        if (player.disconnectRequested()) return false;
        if (event == null && enforceClientState() && !player.isExempted()) {
            event = blockPlacementHandler().begin(packet);
            if (event.isCancelled()) {
                observeRejectedClient(
                        packet, "placementAwaitingData", "Waiting for exact placement facts");
                return blockPlacementHandler().finish(event, false);
            }
        }
        if (event != null
                && packet instanceof PlayerAuthInputPacket input
                && input.getItemUseTransaction() != null
                && input.getInputData()
                        .contains(
                                org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
                                        .PERFORM_ITEM_INTERACTION)) {

            var embedded = blockPlacementHandler().embeddedTransaction(input);
            boolean accepted =
                    embedded != null && blockPlacementHandler().handleTransaction(embedded);
            if (embedded != null && (player.worldDiagnostics() != null
                    || ac.navro.anticheat.util.diagnostics.ItemUseDiagnostics.enabled())) {
                authInputPackets()
                        .itemUse()
                        .traceTransaction(
                                embedded, "auth_input", accepted ? "ACCEPTED" : "REJECTED");
            }
            if (!accepted) {
                observeRejectedClient(
                        packet,
                        "inventoryPredictionRejected",
                        "Embedded item-use transaction rejected");
                event.setCancelled(true);
                return blockPlacementHandler().finish(event, false);
            }
        }
        boolean accepted = observeClient(packet, checked);
        return event == null ? accepted : blockPlacementHandler().finish(event, accepted);
    }

    public void observeClient(BedrockPacket packet) {
        refreshExemptionPermission();
        ac.navro.anticheat.packets.other.VehiclePackets.onPacketReceive(this, packet);
        observeClient(packet, false);
    }

    public void observePredictionSync(
            org.cloudburstmc.protocol.bedrock.packet.MovementPredictionSyncPacket packet) {
        boolean accepted =
                player.predictionSync().receive(packet, player.uniqueId(), player.tick());
        var log = player.worldDiagnostics();
        if (log != null) log.predictionSyncReceived(packet, accepted);
    }

    private void resolveStartGamePosition(PlayerAuthInputPacket input) {
        if (!spawned || pendingStartGamePosition == null || !finite(input.getPosition())) return;
        Vec3 start = pendingStartGamePosition;
        pendingStartGamePosition = null;
        if (awaitingBackendSpawnPosition || teleports.isTeleporting() || player.vehicleData != null)
            return;

        float inputFeetY = input.getPosition().getY() - playerYOffset();
        float zeroDistance = Math.abs(inputFeetY - start.y);
        float eyeDistance = Math.abs(inputFeetY - (start.y - 1.62001F));
        float offset = eyeDistance < zeroDistance ? 1.62001F : 0;
        if (offset != 0) {
            player.acceptPosition(start.down(offset));
            resetMovementHistory();
            teleports.setLastKnowValid(player.position().up(playerYOffset()));
        }
        if (player.worldDiagnostics() != null)
            player.worldDiagnostics()
                    .event(
                            "spawn_position_selected",
                            ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
                                    "offset",
                                    offset,
                                    "zeroDistance",
                                    zeroDistance,
                                    "eyeDistance",
                                    eyeDistance,
                                    "feet",
                                    player.position().toVector3f().toString()));
    }

    private boolean observeClient(BedrockPacket packet, boolean checked) {
        if (packet instanceof PlayerAuthInputPacket) {
            player.getLatencyTracker().observeInputArrival(System.nanoTime());
        }
        if (detectionEnabled
                && ac.navro.anticheat.packets.input.legacy.LegacyMovePlayerPackets
                        .supportsObservations(player.protocolVersion())) {
            if (packet instanceof MovePlayerPacket move)
                return legacyMovePlayerPackets()
                        .receive(move, input -> observeClient(input, checked));
            if (packet
                    instanceof org.cloudburstmc.protocol.bedrock.packet.PlayerActionPacket action)
                legacyMovePlayerPackets().action(action);
            if (packet
                    instanceof
                    org.cloudburstmc.protocol.bedrock.packet.AdventureSettingsPacket settings)
                legacyMovePlayerPackets().adventureSettings(settings);
        }
        applyCheckConfig();
        if (!(packet instanceof PlayerAuthInputPacket)
                && !inventoryInteractions.onPacketReceive(packet, checked)) {
            rejectInventoryInteraction(packet);
            observeRejectedClient(packet, "MultiActions", "Rejected inventory interaction");
            return false;
        }
        boolean forward = true;
        if (detectionEnabled
                && !checked
                && !player.isExempted()
                && packet
                        instanceof
                        org.cloudburstmc.protocol.bedrock.packet.MovementPredictionSyncPacket
                                sync) {
            observePredictionSync(sync);
        }
        if (player.worldDiagnostics() != null) player.worldDiagnostics().client(packet);
        if (packet
                instanceof
                org.cloudburstmc.protocol.bedrock.packet.ItemStackRequestPacket request) {
            transactionValidator.handle(request);
            if (detectionEnabled) inventoryResponseSync.receive(request);
        }
        PlayerInventoryPackets.onPacketReceive(
                player,
                inventory,
                packet,
                item -> {
                    if (detectionEnabled) authInputPackets().itemUse().onHotbarSlotChanged(item);
                });
        packetsFromClient++;
        packetCounts.merge("client:" + packet.getClass().getSimpleName(), 1, Integer::sum);
        long sequence = recordEvent(PacketTrace.Direction.CLIENT, packet);
        if (packet instanceof PlayerAuthInputPacket input) {
            clientInputPackets++;
            clientPosition = input.getPosition();
            if (detectionEnabled && player.isExempted()) return true;
            if (enforceClientState() && !awaitingBackendSpawnPosition)
                authInputPackets().beforeInput(input);
            if (input.getTick() < 0) {
                recordAnomaly(
                        PacketTrace.Direction.CLIENT,
                        sequence,
                        "negativeInputTick",
                        Long.toString(input.getTick()));
                return false;
            }
            lastInputTick = input.getTick();
            boolean movementCoordinates =
                    ac.navro.anticheat.packets.input.legacy.InputPositionDecoder
                            .usesMovementCoordinates(
                                    spawned,
                                    input.getInputData()
                                            .contains(
                                                    org.cloudburstmc.protocol.bedrock.data
                                                            .PlayerAuthInputData.HANDLE_TELEPORT));
            resolveStartGamePosition(input);
            if (detectionEnabled) authInputPackets();

            if (detectionEnabled) vehicleTransitions().prepare(input);
            player.apply(
                    input,
                    world,
                    detectionEnabled ? null : fluidState,
                    movementCoordinates ? playerYOffset() : 0);
            if (!inventoryInteractions.onPacketReceive(input, checked)) {
                rejectInventoryInteraction(input);
                input.setItemStackRequest(null);
                input.getInputData()
                        .remove(
                                org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData
                                        .PERFORM_ITEM_STACK_REQUEST);
                recordAnomaly(
                        PacketTrace.Direction.CLIENT,
                        sequence,
                        "MultiActions",
                        "Rejected embedded inventory interaction");
            }
            if (detectionEnabled) inventoryResponseSync.receive(input);
            if (spawned) {
                world.tickCollisionBlockActors();
                if (detectionEnabled) player.tickPredictionEffects();
                for (EntityCache entity : entities.values())
                    if (entity.getCurrent() != null) {
                        if (detectionEnabled && entity.boat())
                            entity.vehicleSynchronization().tickEntity();
                        else entity.getCurrent().tick();
                        entity.recordCollisionPose(player.tick());
                    }
            }
            boolean skipTravel = teleportHandler.processTeleport(input);
            if (spawned && !detectionEnabled)
                player.collisionPhysics.begin(world, entities, player.tick(), null);
            if (detectionEnabled && !teleports.isHardTeleporting()) {


                if (skipTravel) authInputPackets().finishTeleportConfirmation(input);
                else authInputPackets().run(input);
            }
            tickSnapshots.addLast(player.snapshot(fluidState));
            while (tickSnapshots.size() > (detectionEnabled ? 20 : 4096))
                tickSnapshots.removeFirst();
            if (detectionEnabled
                    && spawned
                    && !player.predictionFlag(
                            org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag.SLEEPING)) {
                player.finishPredictionInput();
                authInputPackets().itemUse().finishInput();
            }
            if (detectionEnabled)
                forward =
                        ac.navro.anticheat.packets.input.PostAuthInputPackets.onPacket(
                                this,
                                input,
                                enforceClientState() && vehicleTransitions().blocked());
            else ac.navro.anticheat.packets.input.PostAuthInputPackets.finishInput(player);
            if (vehicleHardSetback != null) vehicleHardSetback.afterInput(input);
        }
        if (enforceClientState()
                && packet
                        instanceof
                        org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket
                                transaction) {
            var result = PlayerInventoryPackets.onTransactionReceive(this, transaction);
            if (player.worldDiagnostics() != null
                    || ac.navro.anticheat.util.diagnostics.ItemUseDiagnostics.enabled()) {
                authInputPackets()
                        .itemUse()
                        .traceTransaction(transaction, "standalone", result.name());
            }
            if (result == PlayerInventoryPackets.TransactionResult.REJECTED) {
                forward = false;
                recordAnomaly(
                        PacketTrace.Direction.CLIENT,
                        sequence,
                        "inventoryPredictionRejected",
                        "Navro transaction validator rejected");
            }
        } else if (packet instanceof InventoryTransactionPacket transaction
                && player.usesEstimatedClientState()
                && canPredictLocalBlockChanges()
                && transaction.getTransactionType()
                        == org.cloudburstmc.protocol.bedrock.data.inventory.transaction
                                .InventoryTransactionType.ITEM_USE
                && (transaction.getActionType() == 0 || transaction.getActionType() == 2)) {



            var result = PlayerInventoryPackets.onTransactionReceive(this, transaction);
            if (player.worldDiagnostics() != null)
                authInputPackets()
                        .itemUse()
                        .traceTransaction(transaction, "deferred_block_observation", result.name());
        }
        if (packet instanceof NetworkStackLatencyPacket latency) {
            recordAcknowledgment(latency, PacketTrace.Direction.CLIENT, sequence);
        }
        if (packet
                instanceof
                org.cloudburstmc.protocol.bedrock.packet.SetLocalPlayerAsInitializedPacket
                        initialized) {
            spawned = true;


            if (ac.navro.proxy.network.protocol.BedrockProtocolCapabilities
                            .usesInitializationToFinishLoading(player.protocolVersion())
                    && initialized.getRuntimeEntityId() == player.runtimeId()
                    && player.inLoadingScreen) {
                player.currentLoadingScreen = null;
                player.inLoadingScreen = false;
                player.sinceLoadingScreen = 0;
                if (player.worldDiagnostics() != null)
                    player.worldDiagnostics()
                            .event(
                                    "legacy_spawn_initialized",
                                    ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics
                                            .fields(
                                                    "runtimeEntityId",
                                                    initialized.getRuntimeEntityId()));
            }
        }
        if (packet
                        instanceof
                        org.cloudburstmc.protocol.bedrock.packet.InventoryTransactionPacket
                                transaction
                && !detectionEnabled
                && transaction.getTransactionType()
                        == org.cloudburstmc.protocol.bedrock.data.inventory.transaction
                                .InventoryTransactionType.NORMAL) {
            boolean accepted = transactionValidator.handleNormal(transaction);
            if (!accepted)
                recordAnomaly(
                        PacketTrace.Direction.CLIENT,
                        sequence,
                        "inventoryPredictionRejected",
                        "Navro legacy drop prediction rejected; inspection forwarding unchanged");
        }
        return forward;
    }

    public void pollRewindHistory() {
        teleports.pollAuthInputHistory(rewindHistorySize());
        while (predictionHistory.size() > rewindHistorySize()) predictionHistory.pollFirstEntry();
        teleportMotionSeeds.removeIf(
                seed -> seed.inputTick() < player.tick() - rewindHistorySize());
    }

    public long observeRejectedClient(BedrockPacket packet, String check, String detail) {
        packetsFromClient++;
        packetCounts.merge("client:" + packet.getClass().getSimpleName(), 1, Integer::sum);
        long sequence = recordEvent(PacketTrace.Direction.CLIENT, packet);
        if (packet instanceof PlayerAuthInputPacket input) {
            clientInputPackets++;
            var log = player.worldDiagnostics();
            if (log != null)
                log.event(
                        "client_input_rejected",
                        ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
                                "inputTick",
                                input.getTick(),
                                "check",
                                check,
                                "detail",
                                detail,
                                "handleTeleport",
                                input.getInputData()
                                        .contains(
                                                org.cloudburstmc.protocol.bedrock.data
                                                        .PlayerAuthInputData.HANDLE_TELEPORT),
                                "wirePosition",
                                String.valueOf(input.getPosition()),
                                "pendingTeleports",
                                teleports.getQueuedTeleports().size()));
        }
        recordAnomaly(PacketTrace.Direction.CLIENT, sequence, check, detail);
        return sequence;
    }

    public String validateClient(BedrockPacket packet) {
        if (!(packet instanceof PlayerAuthInputPacket input)) {
            return null;
        }
        if (input.getTick() < 0) {
            return "negative client tick";
        }
        if (!finite(input.getPosition()) || !finite(input.getRotation())) {
            return "non-finite client input vector";
        }
        return null;
    }

    public String validateBackend(BedrockPacket packet) {
        if (packet instanceof MovePlayerPacket move && !finite(move.getPosition())) {
            return "non-finite backend player position";
        }
        if (packet instanceof CorrectPlayerMovePredictionPacket correction
                && !finite(correction.getPosition())) {
            return "non-finite backend correction position";
        }
        if (packet instanceof CorrectPlayerMovePredictionPacket correction
                && (!finite(correction.getDelta()) || correction.getTick() < 0)) {
            return "invalid backend correction motion or tick";
        }
        return null;
    }

    public void onProxyBlockCorrection(UpdateBlockPacket packet) {
        serverChunkPackets.onPacket(packet);
        packetCounts.merge("proxy:" + packet.getClass().getSimpleName(), 1, Integer::sum);
        recordEvent(PacketTrace.Direction.PROXY, packet);
    }

    public void observeBackend(BedrockPacket packet) {
        if (suppressVehicleMount(packet)) return;
        if (consumeBackendSync(packet)) return;
        if (packet instanceof StartGamePacket) {
            var supplied = backendSync.takeRuntimePalette();
            var palette = supplied != null ? supplied : configuredRuntimePalette;
            world.setRuntimeBlockPalette(palette);
            backendBlocks.setRuntimeBlockPalette(palette);
            serverChunkPackets.resetPalette();
        }
        serverRewindPackets.capture(player, packet);
        backendBlocks.observe(packet);
        backendInventories.observe(packet);
        inventoryResponseSync.backend(packet);
        if (blockPlacementHandler != null) blockPlacementHandler.observeBackend(packet);
        if (detectionEnabled) {
            authInputPackets().itemUse().observeInventory(packet);
            if (packet instanceof SetEntityDataPacket data)
                authInputPackets().itemUse().observeMetadata(data);
        }
        ac.navro.anticheat.packets.server.ServerDataPackets.onPacket(
                player, packet, backendType == ac.navro.proxy.network.protocol.BackendType.BDS);
        serverChunkPackets.onPacket(packet);
        if (packet instanceof org.cloudburstmc.protocol.bedrock.packet.RemoveEntityPacket remove
                && detectionEnabled) {
            var mounted = vehicleTransitions().announceRemoval(remove.getUniqueEntityId());
            var exitTeleport = detectionEnabled ? vehicleTransitions().lastTeleport() : null;
            if (mounted != null) {
                vehicleTransitions().removalSent(mounted.vehicleUniqueId, player.uniqueId());
                player.queueAcknowledgment(
                        packet,
                        () -> {
                            if (player.vehicleData == mounted && detectionEnabled)
                                vehicleTransitions()
                                        .acknowledged(
                                                mounted.vehicleUniqueId, mounted, exitTeleport);
                        });
            }
        }
        serverEntityPackets.onPacket(packet);
        ac.navro.anticheat.packets.other.VehiclePackets.onPacketSend(this, packet);
        PlayerInventoryPackets.onPacketSend(player, inventory, packet);
        inventoryInteractions.onPacketSend(packet);
        packetsFromBackend++;
        packetCounts.merge("backend:" + packet.getClass().getSimpleName(), 1, Integer::sum);
        long sequence = recordEvent(PacketTrace.Direction.BACKEND, packet);
        if (packet instanceof StartGamePacket start) {
            if (vehicleHardSetback != null) vehicleHardSetback.clear();
            acknowledgedRiderSeat = null;
            if (backendType == ac.navro.proxy.network.protocol.BackendType.BDS) {
                awaitingBackendSpawnPosition = true;
                backendSpawnRevision++;
            }
            world.apply(start);
            acknowledgedTerrainGeneration = backendBlocks.generation();
            player.apply(start);
            pendingStartGamePosition =
                    finite(start.getPlayerPosition()) ? player.position().clone() : null;
            teleports.setLastKnowValid(player.position().up(playerYOffset()));
            backendProfile = BackendProtocolProfile.from(start);
            sendBackendSync(backendSync.begin());
        } else if (backendType == ac.navro.proxy.network.protocol.BackendType.BDS
                && packet instanceof org.cloudburstmc.protocol.bedrock.packet.RespawnPacket respawn
                && (respawn.getRuntimeEntityId() == 0
                        || respawn.getRuntimeEntityId() == player.runtimeId())) {
            pendingStartGamePosition = null;
            if (respawn.getState()
                    == org.cloudburstmc.protocol.bedrock.packet.RespawnPacket.State
                            .SERVER_SEARCHING) {
                awaitingBackendSpawnPosition = true;
                backendSpawnRevision++;
            } else if (respawn.getState()
                            == org.cloudburstmc.protocol.bedrock.packet.RespawnPacket.State
                                    .SERVER_READY
                    && finite(respawn.getPosition())) {
                awaitingBackendSpawnPosition = true;
                final long revision = ++backendSpawnRevision;
                final Vec3 foot = new Vec3(respawn.getPosition()).down(playerYOffset());
                final var supersededTeleports = List.copyOf(teleports.getQueuedTeleports());

                if (authInputPackets != null)
                    authInputPackets.velocityPackets().clearExternalMotion();
                player.queueAcknowledgment(
                        packet,
                        () -> {
                            if (revision != backendSpawnRevision) return;
                            player.vehicleData = null;
                            if (vehicleTransitions != null) vehicleTransitions.clear();
                            player.acceptTeleport(foot, false);
                            if (authInputPackets != null) authInputPackets.reset();
                            fluidState.resetMovement();

                            teleports.getQueuedTeleports().removeAll(supersededTeleports);
                            teleports.clearInterpolation();
                            teleports.resetCorrection();
                            teleports.getAuthInputHistory().clear();
                            predictionHistory.clear();
                            tickSnapshots.clear();
                            motionSeeds.clear();
                            teleportMotionSeeds.clear();
                            teleports.setLastKnowValid(foot.up(playerYOffset()));
                            awaitingBackendSpawnPosition = false;
                            var trace = player.worldDiagnostics();
                            if (trace != null)
                                trace.event(
                                        "backend_spawn_position_acknowledged",
                                        ac.navro.anticheat.util.diagnostics
                                                .WorldCollisionDiagnostics.fields(
                                                "feet", foot.toVector3f().toString()));
                        });
            }
        } else if (packet instanceof ChangeDimensionPacket change) {
            if (vehicleHardSetback != null) vehicleHardSetback.clear();
            pendingStartGamePosition = null;
            if (authInputPackets != null) authInputPackets.velocityPackets().clearExternalMotion();

            final ChangeDimensionPacket snapshot = change.clone();
            final long terrainGeneration = backendBlocks.generation();
            ac.navro.anticheat.packets.input.AuthInputPackets.onPacketSend(
                    player,
                    world,
                    change,
                    () -> {
                        player.vehicleData = null;
                        if (vehicleTransitions != null) vehicleTransitions.clear();
                        acknowledgedRiderSeat = null;
                        world.changeDimension(snapshot.getDimension());
                        acknowledgedTerrainGeneration = terrainGeneration;
                        player.collisionPhysics.reset();
                        player.apply(snapshot);
                        teleports.setLastKnowValid(player.position().up(playerYOffset()));
                        player.resetFlying();
                        fluidState.reset();
                        teleports.getQueuedTeleports().clear();
                        teleports.clearInterpolation();
                        teleports.resetCorrection();
                        teleportMotionSeeds.clear();
                        tickSnapshots.clear();
                        motionSeeds.clear();
                        predictionHistory.clear();
                        teleports.getAuthInputHistory().clear();
                        if (authInputPackets != null) authInputPackets.reset();
                    });
        } else if (packet instanceof LevelChunkPacket || packet instanceof SubChunkPacket) {
            backendChunkPackets++;
        } else if (packet instanceof UpdateBlockPacket
                || packet instanceof UpdateSubChunkBlocksPacket) {
            backendBlockUpdatePackets++;
        } else if (packet instanceof InventoryContentPacket
                || packet instanceof InventorySlotPacket) {
            backendInventoryPackets++;
        } else if (packet instanceof NetworkStackLatencyPacket) {
            backendAckPackets++;
            recordAcknowledgment(
                    (NetworkStackLatencyPacket) packet, PacketTrace.Direction.BACKEND, sequence);
        } else if (packet instanceof SetEntityDataPacket data) {
            EntityCache cached = entities.get(data.getRuntimeEntityId());
            if (cached != null) {
                var snapshot = ac.navro.anticheat.util.EntityMetadataUtil.copy(data.getMetadata());
                var properties = EntityCache.copyProperties(data.getProperties());
                player.queueAcknowledgment(
                        data,
                        () -> {
                            if (entities.get(cached.runtimeId()) != cached) return;
                            cached.metadata(snapshot);
                            cached.properties(properties);
                        });
                cached.lastWireTick(data.getTick());
            }
        } else if (packet instanceof UpdateAttributesPacket attributes) {
            EntityCache cached = entities.get(attributes.getRuntimeEntityId());
            if (cached != null) {
                var snapshot = EntityCache.copyAttributes(attributes.getAttributes());
                player.queueAcknowledgment(
                        attributes,
                        () -> {
                            if (entities.get(cached.runtimeId()) == cached)
                                cached.attributes(snapshot);
                        });
                cached.lastWireTick(attributes.getTick());
            }
        } else if (packet instanceof MobEffectPacket effect) {
            EntityCache cached = entities.get(effect.getRuntimeEntityId());
            if (cached != null) {
                int id = effect.getEffectId(),
                        amplifier = effect.getAmplifier(),
                        duration = effect.getDuration();
                boolean remove = effect.getEvent() == MobEffectPacket.Event.REMOVE;
                player.queueAcknowledgment(
                        packet,
                        () -> {
                            if (entities.get(cached.runtimeId()) == cached)
                                cached.effect(
                                        id, amplifier, duration, remove, player.simulationFrame());
                        });
                cached.lastWireTick(effect.getTick());
            }
        }

        if (packet instanceof MovePlayerPacket move
                && move.getRuntimeEntityId() == player.runtimeId()
                && move.getMode() != MovePlayerPacket.Mode.HEAD_ROTATION) {
            pendingStartGamePosition = null;
            serverPosition = move.getPosition();
            player.apply(move);
            queueMovementTeleport(move, true);
        } else if (packet instanceof CorrectPlayerMovePredictionPacket correction) {
            pendingStartGamePosition = null;
            backendCorrectionPackets++;
            lastCorrectionTick = correction.getTick();
            serverPosition = correction.getPosition();
            if (detectionEnabled
                    && correction.getPredictionType()
                            == org.cloudburstmc.protocol.bedrock.data.PredictionType.VEHICLE) {
                var snapshot = correction.clone();
                var mounted = player.vehicleData;
                player.queueAcknowledgment(
                        packet,
                        () -> {
                            if (mounted != null && player.vehicleData == mounted)
                                authInputPackets().vehicles().correctFromServer(snapshot);
                        });
            } else queueBackendPredictionCorrection(correction);
            var trace = player.worldDiagnostics();
            if (trace != null) {
                trace.beginMotionTrace();
                trace.event(
                        "backend_prediction_correction",
                        ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
                                "sourceTick",
                                correction.getTick(),
                                "position",
                                String.valueOf(correction.getPosition()),
                                "delta",
                                String.valueOf(correction.getDelta()),
                                "onGround",
                                correction.isOnGround(),
                                "predictionType",
                                String.valueOf(correction.getPredictionType())));
            }
        } else if (packet instanceof SetEntityMotionPacket motion) {
            lastVelocityEntityId = motion.getRuntimeEntityId();
            serverVelocity = motion.getMotion();
            entityMotions.put(motion.getRuntimeEntityId(), motion.getMotion());
            if (detectionEnabled && motion.getRuntimeEntityId() == player.runtimeId())
                authInputPackets().velocityPackets().onPacketSend(motion);
            else player.apply(motion);
            if (motion.getRuntimeEntityId() == player.runtimeId() && motion.getMotion() != null) {
                motionSeeds.addLast(
                        new MotionSeed(
                                "SetEntityMotionPacket",
                                motion.getTick(),
                                new ac.navro.anticheat.util.math.Vec3(motion.getMotion()),
                                true));
                while (motionSeeds.size() > 4096) motionSeeds.removeFirst();
            }
        }
        if (packet instanceof AddEntityPacket add) player.apply(add);
        if (packet instanceof SetEntityDataPacket data
                && data.getRuntimeEntityId() == player.runtimeId()
                && data.getMetadata()
                        .containsKey(
                                org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes
                                        .SEAT_OFFSET)) {
            var seat =
                    PacketVector3.of(
                            data.getMetadata()
                                    .get(
                                            org.cloudburstmc.protocol.bedrock.data.entity
                                                    .EntityDataTypes.SEAT_OFFSET));
            player.queueAcknowledgment(
                    packet,
                    () -> acknowledgedRiderSeat = seat != null && seat.finite() ? seat : null);
        }
        if (packet instanceof SetEntityDataPacket data && player.vehicleData == null) {
            player.apply(data);
            if (data.getRuntimeEntityId() == player.runtimeId()) {
                long revision = player.latestPoseMetadataRevision();
                if (revision > player.acknowledgedPoseMetadataRevision()) {
                    player.queueAcknowledgment(
                            data, () -> player.acknowledgePoseMetadata(revision));
                }
            }
        }
        if (packet instanceof UpdateAttributesPacket attributes) {
            if (detectionEnabled) {

                var snapshot = new UpdateAttributesPacket();
                snapshot.setRuntimeEntityId(attributes.getRuntimeEntityId());
                snapshot.setTick(attributes.getTick());
                snapshot.getAttributes().addAll(attributes.getAttributes());
                var trace = player.worldDiagnostics();
                if (trace != null) trace.movementAttributes("movement_attributes_queued", snapshot);
                var legacySprintingAtSend = player.captureLegacyAttributeSprinting();
                long legacySprintRevision = player.queueLegacySprintAttributes(snapshot);
                player.queueAcknowledgment(
                        packet,
                        () -> {
                            player.apply(snapshot, legacySprintingAtSend);
                            player.publishLegacySprintAttributes(legacySprintRevision);
                            if (trace != null)
                                trace.movementAttributes("movement_attributes_applied", snapshot);
                        });
            } else player.apply(attributes);
        }
        if (packet instanceof MobEffectPacket effect) {
            if (detectionEnabled)
                ac.navro.anticheat.packets.player.PlayerEffectPackets.onPacket(player, effect);
            else player.apply(effect);
        }
        if (packet instanceof MovementEffectPacket effect) {
            if (detectionEnabled
                    && effect.getEntityRuntimeId() == player.runtimeId()
                    && effect.getEffectType()
                            == org.cloudburstmc.protocol.bedrock.data.MovementEffectType
                                    .GLIDE_BOOST) {
                effect.setTick(Integer.MIN_VALUE);
                var snapshot = effect.clone();
                player.queueAcknowledgment(packet, () -> player.apply(snapshot));
            } else player.apply(effect);
        }
        if (detectionEnabled && smoothSetback) serverRewindPackets.onPacketSend(packet);
    }

    private ac.navro.anticheat.teleport.data.RewindData queueBackendPredictionCorrection(
            CorrectPlayerMovePredictionPacket packet) {
        if (!detectionEnabled
                || packet.getPredictionType()
                        == org.cloudburstmc.protocol.bedrock.data.PredictionType.VEHICLE)
            return null;
        long includedMotion =
                backendType == ac.navro.proxy.network.protocol.BackendType.BDS
                        ? authInputPackets().velocityPackets().externalMotionSequence()
                        : -1;
        Long sourceTick = inputTickForSimulationFrame(packet.getTick());
        var rewind =
                new ac.navro.anticheat.teleport.data.RewindData(
                        packet.getTick(),
                        new Vec3(packet.getPosition()),
                        new Vec3(packet.getDelta()),
                        packet.isOnGround(),
                        sourceTick == null ? null : predictionHistory.get(sourceTick),
                        playerYOffset(),
                        includedMotion,
                        sourceTick == null ? -1 : sourceTick);
        teleports.queue(
                rewind,
                accept ->
                        player.queueAcknowledgment(
                                packet,
                                () -> {
                                    Long ackId =
                                            player.getLatencyTracker().currentAcknowledgmentId();
                                    Runnable complete =
                                            () -> {
                                                accept.run();
                                                if (backendType
                                                        == ac.navro.proxy.network.protocol
                                                                .BackendType.BDS)
                                                    teleports.supersedeHardCorrection(rewind);
                                                var diagnostics = player.worldDiagnostics();
                                                if (diagnostics != null)
                                                    diagnostics.event(
                                                            "backend_prediction_correction_acknowledged",
                                                            ac.navro.anticheat.util.diagnostics
                                                                    .WorldCollisionDiagnostics
                                                                    .fields(
                                                                            "sourceTick",
                                                                            rewind.tick(),
                                                                            "ackId",
                                                                            ackId,
                                                                            "backendType",
                                                                            backendType.name()));
                                            };
                                    if (backendType
                                            == ac.navro.proxy.network.protocol.BackendType.BDS)
                                        bdsCorrectionAcknowledgmentDispatcher.accept(complete);
                                    else complete.run();
                                }));
        return rewind;
    }

    public Long inputTickForSimulationFrame(long frame) {
        for (var entry : teleports.getAuthInputHistory().descendingMap().entrySet())
            if (entry.getValue().state().simulationFrame() == frame) return entry.getKey();
        return null;
    }

    public long lastInputTick() {
        return lastInputTick;
    }

    public long lastCorrectionTick() {
        return lastCorrectionTick;
    }

    public long lastVelocityEntityId() {
        return lastVelocityEntityId;
    }

    public Vector3f clientPosition() {
        return clientPosition;
    }

    public Vector3f serverPosition() {
        return serverPosition;
    }

    public Vector3f serverVelocity() {
        return serverVelocity;
    }

    public long packetsFromClient() {
        return packetsFromClient;
    }

    public long packetsFromBackend() {
        return packetsFromBackend;
    }

    public long clientInputPackets() {
        return clientInputPackets;
    }

    public long backendCorrectionPackets() {
        return backendCorrectionPackets;
    }

    public long backendAckPackets() {
        return backendAckPackets;
    }

    public long backendChunkPackets() {
        return backendChunkPackets;
    }

    public long backendBlockUpdatePackets() {
        return backendBlockUpdatePackets;
    }

    public long backendInventoryPackets() {
        return backendInventoryPackets;
    }

    public boolean isChunkLoaded(int chunkX, int chunkZ, int dimension) {
        return world.isChunkLoaded(chunkX, chunkZ, dimension);
    }

    public Vector3f entityPosition(long runtimeId) {
        EntityCache entity = entities.get(runtimeId);
        if (entity == null || entity.position() == null) return null;
        PacketVector3 position = entity.position();
        return Vector3f.from(position.x(), position.y(), position.z());
    }

    public Vector3f entityMotion(long runtimeId) {
        return entityMotions.get(runtimeId);
    }

    public CompensatedWorld world() {
        return world;
    }

    public FluidStateTracker fluidState() {
        return fluidState;
    }

    public CompensatedInventory inventory() {
        return inventory;
    }

    public EntityCache entity(long runtimeId) {
        return entities.get(runtimeId);
    }

    public NavroPlayer player() {
        return player;
    }

    public BackendProtocolProfile backendProfile() {
        return backendProfile;
    }

    public ProtocolCollisionWorld collisionWorld() {
        return new ProtocolCollisionWorld(
                world, world.dimension(), entities, player.runtimeId(), player.stackable());
    }

    public PredictionReplay predictionReplay() {
        return new PredictionReplay(collisionWorld());
    }

    public ProtocolEntityTolerance.Sample sampleEntityTolerance() {
        var state = player.collisionPhysics;
        if (state.active() && state.tolerance() != null) {
            var t = state.tolerance();
            return new ProtocolEntityTolerance.Sample(
                    new ProtocolEntityTolerance.Tolerance(
                            t.boat(), t.happyGhast(), t.x(), t.y(), t.z()),
                    state.enforceBoatStep());
        }
        ProtocolEntityTolerance.Sample sample =
                ProtocolEntityTolerance.sample(
                        player.collisionPhysics.active()
                                ? player.collisionPhysics.actors()
                                : ac.navro.anticheat.collision.EntityCollisionPhysics
                                        .snapshotActors(entities),
                        player.previousPosition(),
                        player.boundingBox(),
                        player.vehicleData == null
                                ? Long.MIN_VALUE
                                : player.vehicleData.vehicleRuntimeId,
                        player.vehicleData != null,
                        state.active() ? state.enforceBoatStep() : enforceBoatStep,
                        player.unvalidatedTickEnd().y,
                        state.active() ? state.selectedStartY() : player.velocity().y);
        enforceBoatStep = sample.enforceBoatStep();
        entityTolerance = sample.tolerance();
        player.setEntityTolerance(sample);
        var tolerance = sample.tolerance();
        player.collisionPhysics.setTolerance(
                new ac.navro.anticheat.collision.EntityCollisionPhysics.ToleranceSample(
                        new ac.navro.anticheat.collision.EntityCollisionPhysics.Tolerance(
                                tolerance.boat(),
                                tolerance.happyGhast(),
                                tolerance.x(),
                                tolerance.y(),
                                tolerance.z()),
                        sample.enforceBoatStep()));
        return sample;
    }


    public void restoreEntityToleranceState(ProtocolEntityTolerance.Sample saved) {
        entityTolerance = saved.tolerance();
        enforceBoatStep = saved.enforceBoatStep();
    }

    public ProtocolEntityTolerance.Tolerance entityToleranceState() {
        return entityTolerance;
    }

    public boolean enforceBoatStep() {
        return enforceBoatStep;
    }

    public Map<Long, EntityCache> entities() {
        return Map.copyOf(entities);
    }

    public List<PacketTrace> events() {
        return packetJournal.events();
    }

    public List<PacketAcknowledgment> acknowledgments() {
        return packetJournal.acknowledgments();
    }

    public List<PacketAnomaly> anomalies() {
        return packetJournal.anomalies();
    }

    public List<PlayerTickState> tickSnapshots() {
        return List.copyOf(tickSnapshots);
    }

    public PlayerTickState snapshotAt(long tick) {
        for (PlayerTickState snapshot : tickSnapshots) {
            if (snapshot.tick() == tick) return snapshot;
        }
        return null;
    }

    public boolean restoreTick(long tick) {
        PlayerTickState snapshot = snapshotAt(tick);
        if (snapshot == null) return false;
        player.restore(snapshot, fluidState);
        entityTolerance = player.entityTolerance();
        enforceBoatStep = player.enforceBoatStep();
        return true;
    }

    public List<MotionSeed> motionSeeds() {
        return List.copyOf(motionSeeds);
    }

    public List<ProtocolTeleportMotion> teleportMotionSeeds() {
        return List.copyOf(teleportMotionSeeds);
    }

    public List<ac.navro.anticheat.util.math.Vec3> teleportStartVelocities(long tick) {
        List<ac.navro.anticheat.util.math.Vec3> result = new java.util.ArrayList<>();
        for (ProtocolTeleportMotion seed : teleportMotionSeeds)
            result.addAll(seed.velocitiesForTick(tick));
        return List.copyOf(result);
    }

    public Map<Long, Long> vehicleByRider() {
        return player.vehicleData == null
                ? Map.of()
                : Map.of(player.runtimeId(), player.vehicleData.vehicleRuntimeId);
    }

    public Long entityRuntimeIdByUniqueId(long uniqueId) {
        return uniqueIdToRuntimeId.get(uniqueId);
    }

    public int publishedChunkRadius() {
        return world.getRadius();
    }

    public Vector3i publisherPosition() {
        return world.getRadiusCenter();
    }

    public int publisherRadius() {
        return world.getRadius();
    }

    public void resetMovementHistory() {
        if (authInputPackets != null) authInputPackets.simulation().omittedVelocityFrame = null;
        predictionHistory.clear();
        teleports.getAuthInputHistory().clear();
        fluidState.resetMovement();
        tickSnapshots.clear();
        motionSeeds.clear();
        teleportMotionSeeds.clear();
    }

    public void rememberTeleportMotion(ProtocolTeleportMotion seed) {
        teleportMotionSeeds.addLast(seed);
    }

    public void acceptValidatedMovementBaseline(
            ac.navro.anticheat.data.MovementBounds physical, float yOffset) {
        teleports.setLastKnowValid(physical.box().feetCenter().up(yOffset));
    }

    private float playerYOffsetInternal() {
        if (player.vehicleData == null) return 1.62001F;
        EntityCache vehicle = entities.get(player.vehicleData.vehicleRuntimeId);
        if (vehicle != null && vehicle.boat()) return 0.375F;
        if (vehicle != null && vehicle.horse()) {
            if (acknowledgedRiderSeat != null) return acknowledgedRiderSeat.y() + 1.62001F;
            float seat = vehicle.getDimensions().height() * .75F + 1.27001F;
            if (vehicle.identifier().equals("minecraft:donkey")
                    || vehicle.identifier().equals("minecraft:mule")) seat -= .25F;
            else if (vehicle.identifier().equals("minecraft:skeleton_horse")) seat -= .1875F;
            return seat;
        }
        return 0.0F;
    }

    private long recordEvent(PacketTrace.Direction direction, BedrockPacket packet) {
        return packetJournal.recordEvent(direction, packet);
    }

    private void recordAcknowledgment(
            NetworkStackLatencyPacket packet, PacketTrace.Direction direction, long sequence) {
        packetJournal.recordAcknowledgment(packet, direction, sequence);
    }

    private void recordAnomaly(
            PacketTrace.Direction direction, long sequence, String kind, String detail) {
        packetJournal.recordAnomaly(direction, sequence, kind, detail);
    }

    public int packetCount(String direction, String packetSimpleName) {
        return packetCounts.getOrDefault(direction + ":" + packetSimpleName, 0);
    }

    private static boolean finite(Vector3f value) {
        return value != null
                && Float.isFinite(value.getX())
                && Float.isFinite(value.getY())
                && Float.isFinite(value.getZ());
    }
}
