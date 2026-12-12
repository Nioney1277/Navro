package ac.navro.anticheat.player.data.tracker;

import ac.navro.anticheat.player.NavroPlayer;

import org.cloudburstmc.protocol.bedrock.data.entity.EntityFlag;

import java.util.*;


public final class MovementFlags {
    private final NavroPlayer wire;

    public MovementFlags(NavroPlayer wire) {
        this.wire = wire;
    }

    private final Map<String, Boolean> derived = new HashMap<>();

    public void capture() {
        derived.clear();
    }

    public Map<String, Boolean> snapshot() {
        return Map.copyOf(derived);
    }

    public void restore(Map<String, Boolean> saved) {
        derived.clear();
        derived.putAll(saved);
    }

    private EntityFlag flag(String name) {
        return EntityFlag.valueOf(
                "WALLCLIMBING".equals(name)
                        ? "WALL_CLIMBING"
                        : "SPIN_ATTACK".equals(name) ? "DAMAGE_NEARBY_MOBS" : name);
    }

    public boolean has(String name) {
        return derived.containsKey(name)
                ? derived.get(name)
                : "SPRINTING".equals(name)
                        ? wire.predictionSprinting()
                        : wire.predictionFlag(flag(name));
    }

    public boolean has(int bit) {
        if (bit == 71) return has("DESCEND_THROUGH_BLOCK");
        throw new IllegalArgumentException("Unbound prediction flag " + bit);
    }

    public void set(String name, boolean v) {
        derived.put(name, v);
        wire.setPredictionFlag(flag(name), v);
    }

    public void set(int bit, boolean v) {
        if (bit != 71) throw new IllegalArgumentException("Unbound prediction flag " + bit);
        set("DESCEND_THROUGH_BLOCK", v);
    }

    public boolean isFlying() {
        return wire.flying();
    }
}
