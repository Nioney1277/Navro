package ac.navro.anticheat.data.block;

import ac.navro.anticheat.util.math.Box;

import org.cloudburstmc.nbt.NbtMap;

import java.util.List;

public record NetworkBlockDefinition(
        int networkId, String identifier, NbtMap definition, List<Box> collisionShape) {
    public NetworkBlockDefinition {
        identifier = identifier == null ? "" : identifier;
        collisionShape = collisionShape == null ? null : List.copyOf(collisionShape);
    }

    public boolean collisionKnown() {
        return collisionShape != null;
    }
}
