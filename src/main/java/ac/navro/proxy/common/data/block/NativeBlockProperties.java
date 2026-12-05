package ac.navro.proxy.common.data.block;


public final class NativeBlockProperties {
    private NativeBlockProperties() { }

    public record Properties(int blockId, double hardness, boolean itemFrame, boolean door, boolean upperDoor) { }

    public static Properties forState(NetworkBlockState state) {
        String identifier = state.identifier();
        int id = state.blockId();
        boolean unnamedLegacy = identifier.isEmpty() && state.legacyFullId() >= 0;



        boolean itemFrame = state.is("minecraft:frame") || state.is("minecraft:glow_frame")
                || state.is("minecraft:item_frame") || state.is("minecraft:glow_item_frame")
                || unnamedLegacy && id == 199;
        boolean door = identifier.startsWith("minecraft:") && identifier.endsWith("_door")
                || unnamedLegacy && legacyDoor(id);
        boolean upperDoor = false;
        if (door) {
            if (state.hasProperty("upper_block_bit")) {
                upperDoor = state.booleanProperty("upper_block_bit", false);
            } else {
                var tag = state.stateTag();
                if (tag != null && tag.get("val") instanceof Short data) {
                    upperDoor = (data & 8) != 0;
                } else if (unnamedLegacy) {
                    upperDoor = (state.blockData() & 8) != 0;
                }
            }
        }


        double hardness = state.declaredHardness() != null ? state.declaredHardness()
                : state.originalBdsHardness() != null ? state.originalBdsHardness()
                : state.bedrockProperties() != null ? state.bedrockProperties().hardness() : Double.NaN;
        return new Properties(id, hardness, itemFrame, door, upperDoor);
    }

    private static boolean legacyDoor(int id) {

        return id == 64 || id == 71 || id >= 193 && id <= 197;
    }
}
