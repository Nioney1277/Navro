package ac.navro.anticheat.data.block;

import ac.navro.anticheat.data.protocol.ProtocolDataCache;
import ac.navro.anticheat.util.math.Box;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.cloudburstmc.nbt.NbtMap;






public final class HistoricalCollisionCompatibility {
    public record Shape(int kind, List<Box> boxes) { }
    private record Key(String name, NbtMap states) { }
    private static final ProtocolDataCache<Map<Key, Shape>> TABLES = new ProtocolDataCache<>();
    private static final Shape CUBE = new Shape(1, List.of(new Box(0, 0, 0, 1, 1, 1)));
    private static final Shape EMPTY = new Shape(1, List.of());
    private static final Set<String> CUBES = Set.of(
            "stone", "grass", "dirt", "cobblestone", "bedrock", "planks", "obsidian", "netherrack");
    private static final Set<String> SLABS = Set.of(
            "stone_slab", "stone_slab2", "stone_slab3", "stone_slab4", "wooden_slab");
    private static final Set<String> DOORS = Set.of(
            "wooden_door", "iron_door", "spruce_door", "birch_door", "jungle_door",
            "acacia_door", "dark_oak_door", "crimson_door", "warped_door");

    private HistoricalCollisionCompatibility() { }

    public static boolean supportsProtocol(int protocol) {
        return protocol == 388 || protocol == 389 || protocol == 390 || protocol == 407 || protocol == 408;
    }

    public static Shape forState(int protocol, NbtMap state) {
        if (!supportsProtocol(protocol) || state == null || !(state.get("states") instanceof NbtMap)
                || state.containsKey("val")) return null;
        return TABLES.get(protocol, HistoricalCollisionCompatibility::load)
                .get(new Key(state.getString("name"), state.getCompound("states")));
    }

    public static java.util.function.Function<NbtMap, Shape> lookup(int protocol) {
        if (!supportsProtocol(protocol)) return state -> null;
        var table = TABLES.get(protocol, HistoricalCollisionCompatibility::load);
        return state -> state == null || !(state.get("states") instanceof NbtMap) || state.containsKey("val")
                ? null : table.get(new Key(state.getString("name"), state.getCompound("states")));
    }

    private static Map<Key, Shape> load(int protocol) {
        var result = new HashMap<Key, Shape>();
        for (var state : OriginalBlockStateTables.states(protocol)) {
            String identifier = state.getString("name");
            if (!identifier.startsWith("minecraft:")) continue;
            String name = identifier.substring("minecraft:".length());
            NbtMap properties = state.getCompound("states");
            Shape shape = null;
            if (CUBES.contains(name) || name.startsWith("double_") && SLABS.contains(name.substring(7))) {
                shape = CUBE;
            } else if (Set.of("air", "water", "flowing_water", "lava", "flowing_lava", "web").contains(name)) {
                shape = EMPTY;
            } else if (SLABS.contains(name) && properties.get("top_slot_bit") instanceof Byte top) {
                shape = new Shape(1, List.of(new Box(0, top == 0 ? 0 : .5F, 0,
                        1, top == 0 ? .5F : 1, 1)));
            } else if (DOORS.contains(name)) {
                shape = new Shape(2, List.of());
            }
            if (shape != null) result.put(new Key(identifier, properties), shape);
        }
        return Map.copyOf(result);
    }
}
