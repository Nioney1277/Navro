package ac.navro.proxy.common.data.inventory;

import ac.navro.proxy.common.data.block.*;
import ac.navro.proxy.common.util.ItemUtil;
import ac.navro.proxy.common.util.ProtocolDataCache;
import java.util.*;
import java.util.function.IntFunction;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;


public final class NativeItemPlacementProperties {
    public record Properties(boolean canBePlaced, boolean hasMappedBlock, int blockId,
                             int defaultBlockId, int defaultLegacyFullId) { }
    private static final Properties NONE = new Properties(false, false, 0, 0, 0);
    private static final ProtocolDataCache<Map<String, NetworkBlockState>> BLOCKS = new ProtocolDataCache<>();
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
        if (item == null || item.getDefinition() == null) return NONE;
        String name = BedrockItemMappings.upgrade(ItemUtil.identifier(item), item.getDamage());
        String block = blockName(name);
        if (block.isEmpty()) return NONE;
        if (backendState != null && item.getBlockDefinition() != null) {
            var actual = backendState.apply(item.getBlockDefinition().getRuntimeId());
            if (actual != null && (actual.identifier().equals(block) || actual.identifier().equals(name))) return properties(actual);
        }
        return byName(protocol, name, item.getDamage(), NativeItemDecoder.legacyId(protocol, item));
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
        String block = blockName(name);
        if (block.isEmpty()) return NONE;
        var states = BLOCKS.get(protocol, NativeItemPlacementProperties::blocks);
        NetworkBlockState state = states.get(block);
        if (state == null) state = states.get(BedrockItemMappings.upgrade(block, damage));

        if (state == null && legacyId != BedrockItemMappings.UNKNOWN_ID) {
            int id = legacyId < 0 ? 255 - legacyId : legacyId;
            if (id < 256 || legacyId < 0) {
                var registry = NetworkBlockStateRegistry.forProtocol(protocol, false);
                var candidate = registry.resolve(registry.networkIdForLegacy(BlockStateEncoding.fullId(id, damage)));
                if (candidate != null && candidate.blockId() == id) state = candidate;
            }
        }
        return state == null ? NONE : properties(state);
    }
    private static Map<String, NetworkBlockState> blocks(int protocol) {
        var result = new HashMap<String, NetworkBlockState>();
        for (var state : NetworkBlockStateRegistry.forProtocol(protocol, false).states().values()) {
            result.merge(state.identifier(), state, (a, b) -> a.blockData() <= b.blockData() ? a : b);
        }
        return Map.copyOf(result);
    }
    private static Properties properties(NetworkBlockState state) {
        if (state.blockId() < 0) return NONE;
        return new Properties(state.blockId() != 0, true, state.blockId(), state.blockId(), state.legacyFullId());
    }
}
