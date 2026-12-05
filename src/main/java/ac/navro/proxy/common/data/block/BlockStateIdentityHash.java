package ac.navro.proxy.common.data.block;

import org.cloudburstmc.nbt.NbtMap;


final class BlockStateIdentityHash {
    private BlockStateIdentityHash() { }

    static int of(String name, NbtMap states, Short legacyData) {
        int hash = mix(name.hashCode());
        if (states != null) {
            int properties = 0;
            for (var property : states.entrySet()) {
                Object value = property.getValue();
                int typedValue = value.hashCode() * 31 + value.getClass().getName().hashCode();
                properties += mix(property.getKey().hashCode() * 31 + typedValue);
            }
            hash = hash * 31 + mix(properties);
        }
        return hash * 31 + (legacyData == null ? 0 : mix(legacyData.intValue() + 1));
    }

    private static int mix(int value) {
        value ^= value >>> 16;
        value *= 0x85ebca6b;
        value ^= value >>> 13;
        value *= 0xc2b2ae35;
        return value ^ value >>> 16;
    }
}
