package ac.navro.proxy.common.data.inventory;

import ac.navro.proxy.common.util.ItemUtil;
import java.util.Objects;
import org.cloudburstmc.nbt.NbtMap;
import org.cloudburstmc.protocol.bedrock.data.definitions.ItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.definitions.SimpleItemDefinition;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;


public final class NativeItemDecoder {
    public enum Format { INVENTORY, TRANSACTION, SLOT, DESCRIPTOR }
    private record Definition(int protocol, int legacyId, String identifier, ItemDefinition wire) implements ItemDefinition {
        public String getIdentifier() { return identifier; }
        public int getRuntimeId() { return wire.getRuntimeId(); }
        public boolean isComponentBased() { return wire.isComponentBased(); }
        public NbtMap getComponentData() { return wire.getComponentData(); }
    }
    private NativeItemDecoder() { }
    public static void initialize() {
        for (int protocol : ac.navro.proxy.network.ConnectionProtocols.all())
            if (protocol >= 419) BedrockItemMappings.palette(protocol);
    }
    public static ItemData constructNumeric(int protocol, int id, int damage, int count) {
        if (damage < 0 || damage > 65535) throw new IllegalArgumentException("Expected unsigned 16-bit legacy metadata");
        String name = BedrockItemMappings.wireName(protocol, id, damage);
        int runtime = protocol < 419 ? id : BedrockItemMappings.palette(protocol).getOrDefault(name, Integer.MIN_VALUE);
        if (runtime == Integer.MIN_VALUE) throw new IllegalArgumentException("Item is unavailable in protocol " + protocol + ": " + name);
        return ItemData.builder().definition(new Definition(protocol, id, name, new SimpleItemDefinition(name, runtime, false)))
                .damage(damage).count(count).build();
    }
    public static ItemData decode(int protocol, ItemData wire) { return decode(protocol, wire, Format.INVENTORY); }
    public static ItemData decode(int protocol, ItemData wire, Format format) {
        return decode(protocol, wire, format, null);
    }
    public static ItemData decode(int protocol, ItemData wire, Format format,
            java.util.function.IntFunction<ac.navro.proxy.common.data.block.NetworkBlockState> blockResolver) {
        Objects.requireNonNull(format);
        if (wire == null) return null;
        if (wire.getDefinition() instanceof Definition decoded) {
            if (decoded.protocol() != protocol) throw new IllegalArgumentException("Decoded item belongs to another protocol");
            return wire;
        }
        if (protocol >= 419) BedrockItemMappings.palette(protocol);
        ItemDefinition definition = wire.getDefinition();
        if (definition == null) return wire.toBuilder().definition(new Definition(protocol, 0,
                "minecraft:air", new SimpleItemDefinition("minecraft:air", 0, false))).build();
        String name = definition.getIdentifier();
        int damage = wire.getDamage(), id;
        if (protocol < 419) {
            id = definition.getRuntimeId();
            name = BedrockItemMappings.numericName(id);
        } else {
            var legacy = BedrockItemMappings.legacy(name, damage);
            id = legacy.id();
            damage = legacy.damage();
        }

        if (protocol >= 431 && protocol < 526 && id != BedrockItemMappings.UNKNOWN_ID
                && id < 256 && id != 166 && wire.getBlockDefinition() != null) {
            int runtime = wire.getBlockDefinition().getRuntimeId();
            var block = blockResolver == null
                    ? ac.navro.proxy.common.data.block.NetworkBlockStateRegistry.forProtocol(protocol, false).resolve(runtime)
                    : blockResolver.apply(runtime);
            if (block != null && block.blockId() == (id < 0 ? 255 - id : id)) damage = block.blockData();
        }
        if (wire.getTag() != null && wire.getTag().get("Damage") instanceof Number value) damage = value.intValue();
        if (definition.getRuntimeId() == 0 || "minecraft:air".equals(name)) id = 0;
        return wire.toBuilder().definition(new Definition(protocol, id, name, definition)).damage(damage)
                .tag(ItemUtil.copyTag(wire.getTag()))
                .canPlace(wire.getCanPlace() == null ? null : wire.getCanPlace().clone())
                .canBreak(wire.getCanBreak() == null ? null : wire.getCanBreak().clone()).build();
    }
    static int legacyId(int protocol, ItemData item) {
        ItemData decoded = decode(protocol, item);
        return decoded == null || decoded.getDefinition() == null ? 0 : ((Definition) decoded.getDefinition()).legacyId();
    }
    public static boolean usesBackendDefinition(int protocol, ItemData item) {
        if (item == null || item.getDefinition() == null) return false;
        String name = item.getDefinition().getIdentifier();
        return protocol >= 419 && name != null && !BedrockItemMappings.palette(protocol).containsKey(name);
    }
    public static NativePredictionItems.Traits traits(int protocol, ItemData item) { return NativePredictionItems.resolve(protocol, item); }
    public static NativeItemPlacementProperties.Properties placement(int protocol, ItemData item) {
        return placement(protocol, item, Format.INVENTORY);
    }
    public static NativeItemPlacementProperties.Properties placement(int protocol, ItemData item, Format format) {
        return NativeItemPlacementProperties.resolve(protocol, decode(protocol, item, format));
    }
}
