package ac.navro.proxy.common.data.block;


public final class NativeUseItemOnProperties {
    private NativeUseItemOnProperties() { }
    public record Properties(int flags, int bellAxis, int attachment, int vaultState) {
        public boolean cauldron(){return (flags&1)!=0;}
        public boolean candle(){return (flags&2)!=0;}
        public boolean litCandle(){return (flags&4)!=0;}
        public boolean lectern(){return (flags&8)!=0;}
        public boolean noteblock(){return (flags&16)!=0;}
        public boolean respawnAnchor(){return (flags&32)!=0;}
        public boolean anchorChargeBelowFour(){return (flags&64)!=0;}
        public boolean sign(){return (flags&128)!=0;}
        public boolean tnt(){return (flags&256)!=0;}
        public boolean undamagedCake(){return (flags&512)!=0;}
        public boolean berryDamageNotThree(){return (flags&1024)!=0;}
        public boolean bell(){return (flags&2048)!=0;}
    }
    public static Properties forState(NetworkBlockState state) {
        java.util.Objects.requireNonNull(state, "state");
        if (state.identifier().isEmpty()) return forBlock(state.blockId(), state.blockData());
        String name = state.identifier();
        int flags = 0, axis = -1, attachment = -1, vault = 0;
        if (name.equals("minecraft:cauldron") || name.equals("minecraft:lava_cauldron")) flags |= 1;
        if (name.endsWith("candle")) {
            flags |= 2;
            if (state.booleanProperty("lit", (state.blockData() & 4) != 0)) flags |= 4;
        }
        if (name.equals("minecraft:lectern")) flags |= 8;
        if (name.equals("minecraft:noteblock") || name.equals("minecraft:note_block")) flags |= 16;
        if (name.equals("minecraft:respawn_anchor")) {
            flags |= 32;
            if (state.intProperty("respawn_anchor_charge", state.blockData()) < 4) flags |= 64;
        }
        if (name.endsWith("_sign") || name.equals("minecraft:standing_sign") || name.equals("minecraft:wall_sign")) flags |= 128;
        if (name.equals("minecraft:tnt") || name.equals("minecraft:underwater_tnt")) flags |= 256;
        if (name.equals("minecraft:cake") && state.intProperty("bite_counter", state.blockData()) == 0) flags |= 512;
        if (name.equals("minecraft:sweet_berry_bush") && state.intProperty("growth", state.blockData()) != 3) flags |= 1024;
        if (name.equals("minecraft:bell")) {
            flags |= 2048;
            String facing = state.stringProperty("minecraft:cardinal_direction", "");
            axis = facing.isEmpty() ? ((state.intProperty("direction", state.blockData()) & 1) == 0 ? 2 : 0)
                    : facing.equals("east") || facing.equals("west") ? 0 : 2;
            String mounted = state.stringProperty("attachment", switch ((state.blockData() >> 2) & 3) {
                case 1 -> "hanging"; case 2 -> "side"; case 3 -> "multiple"; default -> "standing";});
            attachment = switch (mounted) {case "hanging" -> 1; case "side" -> 2; case "multiple" -> 3; default -> 0;};
        }
        if (name.equals("minecraft:vault")) {
            String status = state.stringProperty("vault_state", "");
            vault = status.isEmpty() ? 0 : status.equals("active") ? 1 : 2;
        }
        return new Properties(flags, axis, attachment, vault);
    }
    public static Properties forBlock(int id, int metadata) {
        if (metadata < 0 || metadata > BlockStateEncoding.DATA_MASK) throw new IllegalArgumentException("Expected 13-bit block metadata");
        if (id >= 667 && id <= 683) return new Properties(2 | ((metadata & 4) != 0 ? 4 : 0), -1, -1, 0);
        int flags = switch (id) {
            case 118, 465 -> 1;
            case 449 -> 8;
            case 25 -> 16;
            case 527 -> 32 | (metadata < 4 ? 64 : 0);
            case 63, 68 -> 128;
            case 46 -> 256;
            case 92 -> metadata == 0 ? 512 : 0;
            case 462 -> metadata != 3 ? 1024 : 0;
            case 461 -> 2048;
            default -> 0;
        };
        if (flags == 0) {
            String name = LegacyNames.NAMES.get(id);
            if (name != null) return forState(new NetworkBlockState(Integer.MIN_VALUE,
                    BlockStateEncoding.fullId(id, metadata), org.cloudburstmc.nbt.NbtMap.builder().putString("name", name).build()));
        }
        return new Properties(flags, id == 461 ? ((metadata & 1) == 0 ? 2 : 0) : -1,
                id == 461 ? (metadata >> 2) & 3 : -1, 0);
    }
    private static final class LegacyNames {
        static final java.util.Map<Integer,String> NAMES = names();
        private static java.util.Map<Integer,String> names() {
            var names = new java.util.HashMap<Integer,String>();
            for (var state : NetworkBlockStateRegistry.forProtocol(2225, false).states().values())
                if (state.blockId() >= 0 && !state.identifier().isEmpty()) names.putIfAbsent(state.blockId(), state.identifier());
            return java.util.Map.copyOf(names);
        }
    }
}
