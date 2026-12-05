package ac.navro.proxy.prediction.vehicle;

import ac.navro.proxy.prediction.compensated.cache.entity.EntityCache;
import java.util.Set;

public record BoatParameters(boolean buoyant, boolean gravity, float base, Set<String> liquids, Movement movement) {
    public enum Movement { NONE, WAVES, BOBBING }


    public BoatParameters(boolean buoyant, boolean gravity, float base, Set<String> liquids) {
        this(buoyant, gravity, base, liquids, Movement.NONE);
    }

    public static BoatParameters read(EntityCache actor) {
        if (!actor.buoyancyProfileValid() || !Float.isFinite(actor.buoyancyBase())) return null;
        var liquids = actor.buoyancyLiquids();
        if (!Set.of("minecraft:water", "minecraft:flowing_water", "minecraft:lava", "minecraft:flowing_lava").containsAll(liquids)) return null;
        Movement movement = switch (actor.buoyancyMovement()) {
            case "none" -> Movement.NONE;
            case "bobbing" -> Movement.BOBBING;
            default -> Movement.WAVES;
        };
        return new BoatParameters(actor.buoyancyEnabled(), actor.buoyancyAppliesGravity(),
                actor.buoyancyBase(), liquids, movement);
    }

    public static boolean boatPacket(ac.navro.proxy.network.session.SessionState session,
                                     org.cloudburstmc.protocol.bedrock.packet.BedrockPacket packet) {
        long id;
        if (packet instanceof org.cloudburstmc.protocol.bedrock.packet.AddEntityPacket spawn) id = spawn.getRuntimeEntityId();
        else if (packet instanceof org.cloudburstmc.protocol.bedrock.packet.SetEntityDataPacket update) id = update.getRuntimeEntityId();
        else return false;
        var entity = session.entity(id);
        return entity != null && entity.boat();
    }
    public boolean accepts(String identifier) { return buoyant && liquids.contains(identifier); }
}
