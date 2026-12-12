package ac.navro.anticheat.data.inventory;
import ac.navro.anticheat.data.block.BlockPlacementRegistry;
import ac.navro.anticheat.data.block.NetworkBlockState;
import java.util.function.Supplier;
import ac.navro.anticheat.util.ItemUtil;
import java.util.*;
import java.util.function.IntFunction;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;


public final class NativeItemPlacementProperties {
    public record Properties(boolean canBePlaced, boolean hasMappedBlock, int blockId,
                             int defaultBlockId, int defaultLegacyFullId) { }
    private static final Properties NONE = new Properties(false, false, 0, 0, 0);
    public static final class Lookup {
        private final int protocol;
        private BlockPlacementRegistry registry;
        private Lookup(int protocol) { this.protocol = protocol; }
        private BlockPlacementRegistry registry() {
            if (registry == null) registry = BlockPlacementRegistry.forProtocol(protocol);
            return registry;
        }
        public Properties resolve(ItemData item, IntFunction<NetworkBlockState> backendState) {
            return NativeItemPlacementProperties.resolve(protocol,item,backendState,this::registry);
        }
    }
    public static Lookup lookup(int protocol) { return new Lookup(protocol); }
    private NativeItemPlacementProperties() { }
    public static Set<Integer> numericIds() { return BedrockItemMappings.numericIds(); }
    public static Set<String> identifiers() { return BedrockItemMappings.palette(2225).keySet(); }
    public static Properties forNumeric(int id, int damage) {
        if (damage < 0 || damage > 65535) throw new IllegalArgumentException("Expected unsigned 16-bit item metadata");
        return resolve(2225, NativeItemDecoder.constructNumeric(2225, id, damage, 1));
    }
    public static Properties forIdentifier(String name, int damage) {
        if (damage < 0 || damage > 65535) throw new IllegalArgumentException("Expected unsigned 16-bit item metadata");
        name = BedrockItemMappings.normalize(name);
        return byName(2225, BedrockItemMappings.upgrade(name, damage), damage, BedrockItemMappings.UNKNOWN_ID);
    }
    static Properties resolve(int protocol, ItemData item) { return resolve(protocol, item, null); }
    public static Properties resolve(int protocol, ItemData item, IntFunction<NetworkBlockState> backendState) {
        return resolve(protocol,item,backendState,() -> BlockPlacementRegistry.forProtocol(protocol));
    }
    private static Properties resolve(int protocol, ItemData item, IntFunction<NetworkBlockState> backendState,
                                      Supplier<BlockPlacementRegistry> registry) {
        if (item == null || item.getDefinition() == null) return NONE;
        String name = BedrockItemMappings.upgrade(ItemUtil.identifier(item), item.getDamage());
        String block = blockName(name);
        if (block.isEmpty()) return NONE;
        if (backendState != null && item.getBlockDefinition() != null) {
            var actual = backendState.apply(item.getBlockDefinition().getRuntimeId());
            if (actual != null && (actual.identifier().equals(block) || actual.identifier().equals(name))) return properties(actual);
        }
        return byName(registry.get(), name, item.getDamage(), NativeItemDecoder.legacyId(protocol, item));
    }
    private static String blockName(String name) {
        var aliases = NativePredictionItems.RULES.getAsJsonObject("placement");
        var alias = aliases.get(name.replace("minecraft:", ""));
        if (alias != null) return alias.getAsString().isEmpty() ? "" : "minecraft:" + alias.getAsString();
        if (name.endsWith("_sign") && !name.endsWith("_hanging_sign")) {
            String wood = name.substring(0, name.length() - "_sign".length());
            return wood.equals("minecraft:oak") ? "minecraft:standing_sign" : wood + "_standing_sign";
        }
        if (name.endsWith("_bed")) return "minecraft:bed";
        if (name.endsWith("_banner") && !name.endsWith("_wall_banner")) return "minecraft:standing_banner";
        return name;
    }
    private static Properties byName(int protocol, String name, int damage, int legacyId) {
        return byName(BlockPlacementRegistry.forProtocol(protocol),name,damage,legacyId);
    }
    private static Properties byName(BlockPlacementRegistry registry, String name, int damage, int legacyId) {
        String block = blockName(name);
        if (block.isEmpty()) return NONE;
        var state = registry.byName(block);
        if (state == null) state = registry.byName(BedrockItemMappings.upgrade(block, damage));

        if (state == null && legacyId != BedrockItemMappings.UNKNOWN_ID) {
            int id = legacyId < 0 ? 255 - legacyId : legacyId;
            if (id < 256 || legacyId < 0) {
                var candidate = registry.forLegacy(id,damage);
                if (candidate != null && candidate.blockId() == id) state = candidate;
            }
        }
        return state == null ? NONE : properties(state.blockId(),state.legacyFullId());
    }
    private static Properties properties(NetworkBlockState state) {
        return properties(state.blockId(),state.legacyFullId());
    }
    private static Properties properties(int blockId, int fullId) {
        if (blockId < 0) return NONE;
        return new Properties(blockId != 0, true, blockId, blockId, fullId);
    }
}
