package ac.navro.proxy.network.packets.server;

import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.prediction.compensated.cache.entity.EntityCache;
import ac.navro.proxy.prediction.compensated.world.base.CompensatedWorld;
import ac.navro.proxy.player.PacketVector3;
import ac.navro.proxy.player.PlayerState;
import ac.navro.proxy.common.util.EntityMetadataUtil;
import java.util.Map;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataMap;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;
import org.cloudburstmc.protocol.bedrock.packet.*;

public final class ServerEntityPackets {
    private final PlayerState player;
    private final CompensatedWorld world;
    private final Map<Long, EntityCache> entities;
    private final Map<Long, Long> uniqueIdToRuntimeId;
    private final ac.navro.proxy.common.data.entity.NetworkEntityRegistry registry = new ac.navro.proxy.common.data.entity.NetworkEntityRegistry();
    private final EntityMovementPackets movement;

    public ServerEntityPackets(PlayerState player, CompensatedWorld world, Map<Long, EntityCache> entities,
                              Map<Long, Long> uniqueIdToRuntimeId) {
        this.player = player;
        this.world = world;
        this.entities = entities;
        this.uniqueIdToRuntimeId = uniqueIdToRuntimeId;
        this.movement = new EntityMovementPackets(player, entities);
    }

    public void onPacket(BedrockPacket packet) {
        if (movement.onPacket(packet)) return;
        if (packet instanceof AvailableEntityIdentifiersPacket identifiers) {
            registry.replace(identifiers.getIdentifiers());
        }
        if (packet instanceof AddEntityPacket add) {
            EntityCache entity = addToCache(add.getRuntimeEntityId(), add.getUniqueEntityId(), add.getEntityType(),
                    add.getIdentifier(), add.getMetadata(), false);
            if (entity == null) return;
            Vec3 position = new Vec3(add.getPosition()).add(0, -entity.getYOffset(), 0);
            entity.setServerPosition(position);
            entity.init();
            entity.interpolate(position, false);
            entity.metadata(add.getMetadata());
            entity.motion(PacketVector3.of(add.getMotion()));
            if (add.getRotation() != null) entity.yaw(add.getRotation().getY());
            entity.properties(add.getProperties());
            entity.attributes(add.getAttributes());
        }
        if (packet instanceof AddPlayerPacket add) {
            EntityCache entity = addToCache(add.getRuntimeEntityId(), add.getUniqueEntityId(), 63,
                    "minecraft:player", add.getMetadata(), true);
            if (entity == null) return;
            Vec3 position = new Vec3(add.getPosition());
            entity.setServerPosition(position);
            entity.init();
            entity.interpolate(position, false);
            entity.metadata(add.getMetadata());
            entity.motion(PacketVector3.of(add.getMotion()));
            entity.properties(add.getProperties());
        }
        if (packet instanceof RemoveEntityPacket remove) {
            player.queueAcknowledgment(packet, () -> {


                Long key = uniqueIdToRuntimeId.remove(remove.getUniqueEntityId());
                if (key != null) {
                    if (player.vehicleData != null && player.vehicleData.vehicleRuntimeId == key) player.vehicleData = null;
                    entities.remove(key);
                }
            });
        }
    }

    private EntityCache addToCache(long runtimeId, long uniqueId, int type, String identifier,
                                    EntityDataMap metadata, boolean playerEntity) {
        if (runtimeId == player.runtimeId()) return null;
        if (playerEntity) identifier = "minecraft:player";


        boolean pe17Firework = player.protocolVersion() == 291 && type == 72;
        if (pe17Firework && (identifier == null || identifier.isBlank())) {
            identifier = "minecraft:fireworks_rocket";
        }

        if (identifier == null || identifier.isBlank()) return null;
        type = registry.type(identifier, type);
        Float width = EntityMetadataUtil.getFloat(metadata, EntityDataTypes.WIDTH);
        Float height = EntityMetadataUtil.getFloat(metadata, EntityDataTypes.HEIGHT);
        boolean boat = "minecraft:boat".equalsIgnoreCase(identifier) || "minecraft:chest_boat".equalsIgnoreCase(identifier);
        boolean horse = EntityCache.equine(identifier);
        if (!playerEntity && !boat && !horse && !pe17Firework && (width == null || height == null)) return null;
        float definitionWidth = pe17Firework ? 0.25F : playerEntity ? 0.6F : boat ? 1.4F : width != null ? width : 1.3964844F;
        float definitionHeight = pe17Firework ? 0.25F : playerEntity ? 1.8F : boat ? 0.455F : height != null ? height : 1.6F;
        float definitionOffset = playerEntity ? 1.62001F : boat ? 0.375F : 0F;
        EntityCache entity = new EntityCache(player, runtimeId, uniqueId, type, identifier, definitionWidth,
                definitionHeight, definitionOffset, playerEntity || boat, world.dimension());
        entities.put(runtimeId, entity);
        uniqueIdToRuntimeId.put(uniqueId, runtimeId);
        return entity;
    }

    public void afterSend(BedrockPacket packet) {
        movement.afterSend(packet);
    }

    public boolean sendVehicleReset(java.util.List<BedrockPacket> packets,
                                    java.util.function.Function<java.util.List<BedrockPacket>, Boolean> transport) {
        return movement.sendVehicleReset(packets, transport);
    }
}
