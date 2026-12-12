package ac.navro.anticheat.data.block;
import static ac.navro.anticheat.data.block.NativeFluidBlockProperties.*;

import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Direction;
import java.io.BufferedInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.cloudburstmc.nbt.NbtMap;






public final class LegacyBlockProperties {
    public enum Origin { GEYSER_LEGACY, LEGACY_FAMILY, MATERIAL_FALLBACK }
    private record Key(String name, short data) { }
    private record Entry(Properties properties, Origin origin) { }
    private static final List<Box> CUBE = List.of(new Box(0, 0, 0, 1, 1, 1));
    private static final List<Box> FENCE_CORE = List.of(new Box(.375F, 0, .375F, .625F, 1.5F, .625F));
    private static final List<Box> WALL_CORE = List.of(new Box(.25F, 0, .25F, .75F, 1.5F, .75F));

    private LegacyBlockProperties() { }

    private static final ac.navro.anticheat.data.protocol.ProtocolDataCache<Map<Key, Entry>> TABLES =
            new ac.navro.anticheat.data.protocol.ProtocolDataCache<>();

    public static boolean supportsProtocol(int protocol) {
        return protocol == 282 || protocol == 291 || protocol == 313 || protocol == 332 || protocol == 340 || protocol == 354 || protocol == 361;
    }

    private static Map<Key, Entry> entries(int protocol) {
        if (!supportsProtocol(protocol))
            throw new IllegalArgumentException("Unreviewed legacy geometry protocol " + protocol);
        return TABLES.get(protocol, LegacyBlockProperties::load);
    }

    private static Key key(NbtMap state) {
        return state != null && state.get("val") instanceof Short data
                ? new Key(state.getString("name"), data) : null;
    }

    public static List<Box> collision(NbtMap identity) {
        return collision(291, identity);
    }

    public static List<Box> collision(int protocol, NbtMap identity) {
        Key key = key(identity);
        var entry = key == null ? null : entries(protocol).get(key);
        return entry == null ? null : entry.properties.generic();
    }

    public static Properties fluid(NetworkBlockState state) {
        return fluid(291, state);
    }

    public static Properties fluid(int protocol, NetworkBlockState state) {
        Key key = state == null ? null : key(state.stateTag());
        var entry = key == null ? null : entries(protocol).get(key);
        return entry == null ? null : entry.properties;
    }

    public static java.util.function.Function<NetworkBlockState, Properties> lookup(int protocol) {
        var table = entries(protocol);
        return state -> {
            Key key = state == null ? null : key(state.stateTag());
            var entry = key == null ? null : table.get(key);
            return entry == null ? null : entry.properties;
        };
    }

    public static Origin origin(NbtMap identity) {
        return origin(291, identity);
    }

    public static Origin origin(int protocol, NbtMap identity) {
        Key key = key(identity);
        var entry = key == null ? null : entries(protocol).get(key);
        return entry == null ? null : entry.origin;
    }

    private static Map<Key, Entry> load(int protocol) {
        Map<Integer, List<Box>> geyser = legacyShapes();
        Map<NbtMap, Integer> legacy = OriginalBlockStateTables.legacy(protocol);



        Map<NbtMap, Integer> reviewedGeyserIds = protocol == 332 || protocol == 340 || protocol == 354 || protocol == 361
                ? OriginalBlockStateTables.legacy(313) : legacy;
        var result = new HashMap<Key, Entry>();
        for (var exported : OriginalBlockStateTables.states(protocol)) {
            Key key = key(exported);
            if (key == null) throw new IllegalStateException("Invalid legacy identity for " + protocol);
            var identity = NbtMap.builder().putString("name", key.name).putShort("val", key.data).build();
            int full = legacy.getOrDefault(identity, -1);
            int id = full < 0 ? -1 : full >> BlockStateEncoding.DATA_BITS;
            int data = Short.toUnsignedInt(key.data);
            String name = key.name;
            boolean water = name.equals("minecraft:water") || name.equals("minecraft:flowing_water");
            boolean lava = name.equals("minecraft:lava") || name.equals("minecraft:flowing_lava");
            boolean fence = name.equals("minecraft:fence") || name.endsWith("_fence");
            boolean pane = name.endsWith("glass_pane") || name.equals("minecraft:iron_bars");
            boolean stairs = name.endsWith("_stairs");
            boolean wall = name.endsWith("_wall");
            boolean chorus = name.equals("minecraft:chorus_plant");
            boolean gate = name.equals("minecraft:fence_gate") || name.endsWith("_fence_gate");
            boolean geyserIdentityMatches = full >= 0
                    && reviewedGeyserIds.getOrDefault(identity, -1) == full;
            List<Box> shape = !geyserIdentityMatches ? null : geyser.get(id << 6 | data);
            Origin origin = Origin.GEYSER_LEGACY;
            if (water || lava || name.equals("minecraft:air") || name.equals("minecraft:web")) {
                shape = List.of();
                origin = Origin.LEGACY_FAMILY;
            } else if (shape == null) {
                origin = Origin.LEGACY_FAMILY;
                if (fence) shape = FENCE_CORE;
                else if (wall) shape = WALL_CORE;
                else if (pane) shape = List.of(new Box(.4375F, 0, .4375F, .5625F, 1, .5625F));
                else if (stairs) shape = straightStair(data);
                else {
                    var material = BedrockBlockProperties.forState(protocol, identity);
                    if (material == null) continue;
                    shape = material.blocksMotion() ? CUBE : List.of();
                    origin = Origin.MATERIAL_FALLBACK;
                }
            }
            int flags = (water ? WATER : 0) | (lava ? LAVA : 0);
            if (water || lava || name.equals("minecraft:web")) flags |= PASS_THROUGH;
            if (fullCube(shape)) flags |= STURDY;
            if (fence) flags |= FENCE | MAPPED_FENCE;
            if (pane) flags |= PANE;
            if (stairs) flags |= STAIRS;
            if (wall) flags |= WALL | MAPPED_WALL;
            if (chorus) flags |= CHORUS;
            if (name.equals("minecraft:chorus_flower")) flags |= CHORUS_FLOWER;
            if (name.endsWith("shulker_box")) flags |= SHULKER;
            if (name.contains("glass") || name.contains("leaves") || name.endsWith("ice")
                    || name.equals("minecraft:glowstone") || name.equals("minecraft:sea_lantern"))
                flags |= CONNECTION_EXCEPTION;
            Direction face = null;
            if (gate) {
                flags |= FENCE_GATE;
                face = switch (data & 3) {
                    case 0 -> Direction.SOUTH;
                    case 1 -> Direction.WEST;
                    case 2 -> Direction.NORTH;
                    default -> Direction.EAST;
                };
            }
            result.put(key, new Entry(new Properties(id, data, flags, face, shape,
                    wall ? WALL_CORE : List.of(), 0, List.of()), origin));
        }
        return Map.copyOf(result);
    }

    private static boolean fullCube(List<Box> shape) {
        if (shape.size() != 1) return false;
        Box box = shape.getFirst();
        return box.minX == 0 && box.minY == 0 && box.minZ == 0
                && box.maxX == 1 && box.maxY == 1 && box.maxZ == 1;
    }

    private static List<Box> straightStair(int data) {
        boolean top = (data & 4) != 0;
        Box base = new Box(0, top ? .5F : 0, 0, 1, top ? 1 : .5F, 1);
        float minY = top ? 0 : .5F, maxY = top ? .5F : 1;
        Box step = switch (data & 3) {
            case 0 -> new Box(.5F, minY, 0, 1, maxY, 1);
            case 1 -> new Box(0, minY, 0, .5F, maxY, 1);
            case 2 -> new Box(0, minY, .5F, 1, maxY, 1);
            default -> new Box(0, minY, 0, 1, maxY, .5F);
        };
        return List.of(base, step);
    }

    private static Map<Integer, List<Box>> legacyShapes() {
        try (var raw = LegacyBlockProperties.class.getResourceAsStream("/navro/geyser-collisions.bin")) {
            if (raw == null) throw new IOException("Missing Geyser geometry");
            try (var input = new DataInputStream(new BufferedInputStream(raw))) {
                if (input.readInt() != 0x424f4152 || input.readInt() != 2)
                    throw new IOException("Invalid Geyser geometry");
                int count = input.readUnsignedShort();
                var shapes = new ArrayList<List<Box>>(count);
                for (int i = 0; i < count; i++) {
                    int length = input.readUnsignedShort();
                    var boxes = new ArrayList<Box>(length);
                    for (int j = 0; j < length; j++) boxes.add(new Box(input.readFloat(), input.readFloat(),
                            input.readFloat(), input.readFloat(), input.readFloat(), input.readFloat()));
                    shapes.add(List.copyOf(boxes));
                }
                int mappings = input.readInt();
                if (mappings < 0 || mappings > 2_000_000) throw new IOException("Invalid Geyser mapping count");
                var result = new HashMap<Integer, List<Box>>();
                for (int i = 0; i < mappings; i++) {
                    int legacy = input.readInt(), shape = input.readUnsignedShort();
                    if (shape >= shapes.size()) throw new IOException("Invalid Geyser shape index");
                    result.put(legacy, shapes.get(shape));
                }
                return Map.copyOf(result);
            }
        } catch (IOException error) {
            throw new IllegalStateException("Cannot load PE 1.7 compatibility geometry", error);
        }
    }
}
