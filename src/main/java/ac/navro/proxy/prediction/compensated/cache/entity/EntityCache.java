package ac.navro.proxy.prediction.compensated.cache.entity;

import ac.navro.anticheat.data.EntityDimensions;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.prediction.compensated.cache.entity.state.CachedEntityState;
import ac.navro.proxy.player.PacketVector3;
import ac.navro.proxy.player.PlayerState;
import ac.navro.proxy.common.util.EntityMetadataUtil;
import java.util.ArrayDeque;
import java.util.EnumMap;
import java.util.List;
import org.cloudburstmc.protocol.bedrock.data.AttributeData;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataMap;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityDataTypes;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;
import org.cloudburstmc.protocol.bedrock.data.entity.EntityProperties;

public final class EntityCache {
    private final PlayerState player;
    private final long runtimeId, uniqueId;
    private final int entityType, dimension;
    private final String identifier;
    private final float definitionWidth, definitionHeight, definitionOffset;
    private EntityDimensions dimensions;
    private Vec3 serverPosition = Vec3.ZERO, acknowledgedPosition = Vec3.ZERO;
    private long forcedPositionRevision, physicsRevision;
    public Vec3 acknowledgedPosition() { return acknowledgedPosition.clone(); }
    public long forcedPositionRevision() { return forcedPositionRevision; }
    public void forcePosition() {
        forcedPositionRevision++;
        collisionInterpolationTicks = 0;
        collisionHistory.clear();
    }
    public long physicsRevision() { return physicsRevision; }
    private boolean inVehicle;
    private EntityDataMap metadata = new EntityDataMap();
    private final EnumMap<EntityFlag, Boolean> collisionFlags = new EnumMap<>(EntityFlag.class);
    private boolean hasCollisionFlags;
    private long standingRevision;
    public long standingRevision() { return standingRevision; }
    private EntityProperties properties = new EntityProperties();
    private List<AttributeData> attributes = List.of();
    private long lastWireTick, queuedPositionUpdateSequence, appliedPositionUpdateSequence;
    private CachedEntityState current;
    private static final int COLLISION_HISTORY_TICKS = 8;
    private record CollisionPose(long tick, long forcedRevision, Box box) { }
    private final ArrayDeque<CollisionPose> collisionHistory = new ArrayDeque<>(COLLISION_HISTORY_TICKS);
    private int collisionInterpolationTicks;
    public boolean affectedByOffset;

    public EntityCache(PlayerState player, long runtimeId, long uniqueId, int entityType,
                        String identifier, float definitionWidth, float definitionHeight,
                        float definitionOffset, boolean affectedByOffset, int dimension) {
        this.player = player;
        this.runtimeId = runtimeId;
        this.uniqueId = uniqueId;
        this.entityType = entityType;
        this.identifier = identifier;
        this.definitionWidth = definitionWidth;
        this.definitionHeight = definitionHeight;
        this.definitionOffset = definitionOffset;
        this.affectedByOffset = affectedByOffset;
        this.dimension = dimension;
        dimensions = EntityDimensions.fixed(definitionWidth, definitionHeight);
    }

    public void metadata(EntityDataMap update) {
        if (update == null) return;
        physicsRevision++;
        if (update.getFlags() != null) {
            if (update.getFlags().containsKey(EntityFlag.STANDING)) standingRevision++;
            collisionFlags.putAll(update.getFlags());
            hasCollisionFlags = true;
        }
        update.forEach((type, value) -> metadata.put(type, value instanceof EnumMap<?, ?> flags ? flags.clone() : value));
        Float storedWidth = EntityMetadataUtil.getFloat(metadata, EntityDataTypes.WIDTH);
        Float storedHeight = EntityMetadataUtil.getFloat(metadata, EntityDataTypes.HEIGHT);
        dimensions = EntityDimensions.fixed(storedWidth == null ? definitionWidth : storedWidth,
                storedHeight == null ? definitionHeight : storedHeight);
        if (boat()) dimensions = EntityDimensions.fixed(definitionWidth, definitionHeight);
        Float storedScale = EntityMetadataUtil.getFloat(metadata, EntityDataTypes.SCALE);
        if (storedScale != null) dimensions = dimensions.hardScaled(storedScale);
    }

    public Boolean collidableFlag() { return hasCollisionFlags ? Boolean.TRUE.equals(collisionFlags.get(EntityFlag.COLLIDABLE)) : null; }
    public boolean stackable() { return Boolean.TRUE.equals(collisionFlags.get(EntityFlag.STACKABLE)); }
    public boolean fallingBlock() { return "minecraft:falling_block".equalsIgnoreCase(identifier); }
    public boolean happyGhast() { return "minecraft:happy_ghast".equalsIgnoreCase(identifier); }
    public boolean isPlayerEntity() { return "minecraft:player".equalsIgnoreCase(identifier); }
    public boolean boat() {
        return entityType == 90 || entityType == 218 || "minecraft:boat".equalsIgnoreCase(identifier)
                || "minecraft:chest_boat".equalsIgnoreCase(identifier);
    }
    public boolean horse() { return equine(identifier); }
    public static boolean equine(String identifier) {
        return java.util.Set.of("minecraft:horse", "minecraft:donkey", "minecraft:mule",
                "minecraft:skeleton_horse", "minecraft:zombie_horse").contains(identifier == null ? "" : identifier);
    }
    public boolean flagOr(EntityFlag flag, boolean fallback) { return collisionFlags.getOrDefault(flag, fallback); }
    public boolean flag(EntityFlag flag) { return Boolean.TRUE.equals(collisionFlags.get(flag)); }
    public float attribute(String name, float fallback) {
        for (var attribute : attributes) if (name.equals(attribute.getName()) && Float.isFinite(attribute.getValue()))
            return attribute.getValue();
        return fallback;
    }
    private long motionRevision, rotationRevision;
    private float yaw;
    public long motionRevision() { return motionRevision; }
    public long rotationRevision() { return rotationRevision; }
    public float yaw() { return yaw; }
    public void yaw(float value) { if (Float.isFinite(value)) { yaw = value; rotationRevision++; } }
    private final java.util.Map<Integer, Effect> effects = new java.util.HashMap<>();
    private record Effect(int amplifier, long expires) { }
    public void effect(int id, int amplifier, int duration, boolean remove, long tick) {
        physicsRevision++;
        if (remove) effects.remove(id); else effects.put(id, new Effect(amplifier, tick + Math.max(0, duration)));
    }
    public int effectLevel(int id, long tick) {
        var effect = effects.get(id);
        return effect == null || effect.expires <= tick ? 0 : effect.amplifier + 1;
    }
    public boolean isBoat() { return boat(); }
    public boolean isMinecart() { return entityType == 84 || entityType == 98 || entityType == 96 || entityType == 97 || entityType == 100; }
    public float getYOffset() { return affectedByOffset ? definitionOffset : 0; }
    public EntityDimensions getDimensions() { return dimensions; }
    public CachedEntityState getCurrent() { return current; }
    private ac.navro.proxy.prediction.vehicle.VehicleSynchronization vehicleSynchronization;
    public ac.navro.proxy.prediction.vehicle.VehicleSynchronization vehicleSynchronization() {
        if (vehicleSynchronization == null)
            vehicleSynchronization = new ac.navro.proxy.prediction.vehicle.VehicleSynchronization(this, player);
        return vehicleSynchronization;
    }
    public Vec3 getServerPosition() { return serverPosition; }
    private Float serverYaw;
    public float serverYaw() {
        if (serverYaw == null) serverYaw = ac.navro.proxy.prediction.vehicle.VehicleSynchronization.controlEndYaw(yaw);
        return serverYaw;
    }
    public void serverYaw(float value) { if (Float.isFinite(value)) serverYaw = value; }
    public void setServerPosition(Vec3 value) { serverPosition = value; }
    public void init() { current = new CachedEntityState(player, this); collisionHistory.clear(); }
    public void recordCollisionPose(long tick) {
        if (!(boat() || happyGhast()) || current == null) return;
        Box box = current.getBoundingBox();
        if (!box.isValid()) return;
        if (!collisionHistory.isEmpty() && collisionHistory.peekLast().tick() == tick) collisionHistory.removeLast();
        collisionHistory.addLast(new CollisionPose(tick, forcedPositionRevision, box));
        while (collisionHistory.size() > COLLISION_HISTORY_TICKS) collisionHistory.removeFirst();
    }
    public List<Box> collisionHistory(long tick) {
        if (!(boat() || happyGhast()) || collisionInterpolationTicks <= 0) return List.of();
        var boxes = new java.util.ArrayList<Box>();
        for (var pose : collisionHistory) {
            if (pose.forcedRevision() == forcedPositionRevision
                    && tick >= pose.tick() && tick - pose.tick() <= collisionInterpolationTicks)
                boxes.add(pose.box());
        }
        var interpolator = current == null ? null : current.getInterpolator();
        if (interpolator != null && interpolator.isInterpolating() && interpolator.getTargetPos() != null) {
            Box target = current.calculateBoundingBox(interpolator.getTargetPos());
            if (target.isValid() && boxes.stream().noneMatch(target::equals)) boxes.add(target);
        }
        return List.copyOf(boxes);
    }
    public void collisionInterpolationTicks(int ticks) {
        collisionInterpolationTicks = Math.max(0, Math.min(COLLISION_HISTORY_TICKS, ticks));
    }
    public void interpolate(Vec3 position, boolean lerp) {
        interpolate(position, lerp, lerp ? 3 : 0);
    }
    public void interpolate(Vec3 position, boolean lerp, int steps) {
        acknowledgedPosition = position.clone();
        if (!lerp) {
            collisionInterpolationTicks = 0;
            collisionHistory.clear();
            current.getInterpolator().clear();
            current.setTeleportPos(position);
        } else if (current.getInterpolator() != null) {
            collisionInterpolationTicks = Math.max(3, Math.min(COLLISION_HISTORY_TICKS, steps));
            recordCollisionPose(player.tick());
            current.getInterpolator().refreshPositionAndAngles(position, collisionInterpolationTicks);
        }
    }
    public long nextPositionUpdateSequence() { return ++queuedPositionUpdateSequence; }
    public void interpolate(Vec3 position, boolean lerp, long sequence) {
        interpolate(position, lerp);
        appliedPositionUpdateSequence = sequence;
    }
    public void interpolate(Vec3 position, boolean lerp, long sequence, int steps) {
        interpolate(position, lerp, steps);
        appliedPositionUpdateSequence = sequence;
    }
    public long queuedPositionUpdateSequence() { return queuedPositionUpdateSequence; }
    public long appliedPositionUpdateSequence() { return appliedPositionUpdateSequence; }
    public long runtimeId() { return runtimeId; }
    public long uniqueId() { return uniqueId; }
    public int entityType() { return entityType; }
    public int dimension() { return dimension; }
    public String identifier() { return identifier; }
    public PacketVector3 position() { return current == null ? null : wire(current.getPos()); }
    public PacketVector3 previousPosition() { return current == null ? null : wire(current.getPrevPos()); }
    public Box collisionBox() { return current == null ? null : current.getBoundingBox(); }
    public Box previousCollisionBox() { return current == null ? null : current.getBoundingBox(0); }
    private static PacketVector3 wire(Vec3 value) { return new PacketVector3(value.x, value.y, value.z); }
    public EntityDataMap metadata() { return metadata; }
    public EntityProperties properties() { return properties; }
    public void properties(EntityProperties value) {
        if (value == null) return;
        var integers = new java.util.LinkedHashMap<Integer, org.cloudburstmc.protocol.bedrock.data.entity.IntEntityProperty>();
        var floats = new java.util.LinkedHashMap<Integer, org.cloudburstmc.protocol.bedrock.data.entity.FloatEntityProperty>();
        for (var property : properties.getIntProperties()) integers.put(property.getIndex(), property);
        for (var property : properties.getFloatProperties()) floats.put(property.getIndex(), property);
        for (var property : value.getIntProperties()) integers.put(property.getIndex(), property);
        for (var property : value.getFloatProperties()) floats.put(property.getIndex(), property);
        var updated = new EntityProperties();
        updated.getIntProperties().addAll(integers.values());
        updated.getFloatProperties().addAll(floats.values());
        properties = updated;
    }
    public static EntityProperties copyProperties(EntityProperties value) {
        var copy = new EntityProperties();
        if (value != null) {
            copy.getIntProperties().addAll(value.getIntProperties());
            copy.getFloatProperties().addAll(value.getFloatProperties());
        }
        return copy;
    }
    public List<AttributeData> attributes() { return attributes; }
    public void attributes(List<AttributeData> value) {
        physicsRevision++;
        var updated = new java.util.LinkedHashMap<String, AttributeData>();
        for (var attribute : attributes) updated.put(attribute.getName(), attribute);
        for (var attribute : copyAttributes(value)) updated.put(attribute.getName(), attribute);
        attributes = List.copyOf(updated.values());
    }
    public static List<AttributeData> copyAttributes(List<AttributeData> value) {
        if (value == null) return List.of();
        return value.stream().map(attribute -> new AttributeData(attribute.getName(), attribute.getMinimum(),
                attribute.getMaximum(), attribute.getValue(), attribute.getDefaultMinimum(), attribute.getDefaultMaximum(),
                attribute.getDefaultValue(), attribute.getModifiers() == null ? null : List.copyOf(attribute.getModifiers()))).toList();
    }

    public record VehiclePose(Vec3 velocity, float angularVelocity, boolean ground,
                              long forced, long motion, long rotation, long positionSequence) { }
    private VehiclePose vehiclePose;
    public VehiclePose vehiclePose() {
        return vehiclePose != null && vehiclePose.forced == forcedPositionRevision
                && vehiclePose.motion == motionRevision && vehiclePose.rotation == rotationRevision
                && vehiclePose.positionSequence == appliedPositionUpdateSequence ? vehiclePose : null;
    }
    public void publishVehiclePose(Vec3 previous, Vec3 position, Vec3 velocity, float yaw,
                                   float angularVelocity, boolean ground) {
        if (current == null) return;

        current.setInterpolator(new ac.navro.proxy.common.util.reach.PositionInterpolator(current));
        current.setPrevPos(previous.clone());
        current.setPos(position.clone());
        this.yaw = yaw;
        this.motion = new PacketVector3(velocity.x, velocity.y, velocity.z);
        if (vehicleSynchronization != null) vehicleSynchronization.publish(ground);
        vehiclePose = new VehiclePose(velocity.clone(), angularVelocity, ground,
                forcedPositionRevision, motionRevision, rotationRevision, appliedPositionUpdateSequence);
    }
    public PacketVector3 motion() { return motion; }
    private PacketVector3 motion;
    public void motion(PacketVector3 value) { motion = value; motionRevision++; }
    public long lastWireTick() { return lastWireTick; }
    public void lastWireTick(long value) { lastWireTick = value; }
    public boolean inVehicle() { return inVehicle; }
    public void inVehicle(boolean value) { inVehicle = value; }
}
