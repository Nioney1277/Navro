package ac.navro.anticheat.data.block;

import ac.navro.anticheat.util.ItemUtil;
import java.util.Objects;
import org.cloudburstmc.nbt.NbtMap;


public final class BlockStateIdentity {
    private final String name;
    private final NbtMap properties;
    private final Short metadata;
    private final int hash;

    private BlockStateIdentity(NbtMap owned) {
        name=owned.getString("name");
        properties=owned.getCompound("states");
        metadata=owned.get("val") instanceof Short value?value:null;
        hash=31*(31*name.hashCode()+properties.hashCode())+Objects.hashCode(metadata);
    }

    public static BlockStateIdentity fromTag(NbtMap tag) {
        return fromOwnedTag(ItemUtil.copyTag(tag));
    }


    static BlockStateIdentity fromOwnedTag(NbtMap tag) {
        return tag==null?null:new BlockStateIdentity(tag);
    }

    @Override public int hashCode() { return hash; }
    @Override public boolean equals(Object other) {
        return this==other || other instanceof BlockStateIdentity identity
                && hash==identity.hash && name.equals(identity.name)
                && Objects.equals(metadata,identity.metadata) && properties.equals(identity.properties);
    }
}
