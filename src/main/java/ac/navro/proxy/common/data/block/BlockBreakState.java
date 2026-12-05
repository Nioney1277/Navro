package ac.navro.proxy.common.data.block;


public record BlockBreakState(NetworkBlockState networkState, NativeBlockProperties.Properties nativeState) {
    public double hardness() {
        if (networkState.declaredHardness() != null) return networkState.declaredHardness();
        if (networkState.originalBdsHardness() != null) return networkState.originalBdsHardness();
        var physical = networkState.bedrockProperties();
        return physical == null ? nativeState.hardness() : physical.hardness();
    }

    public boolean isAir() {
        return networkState.is("minecraft:air") || networkState.is("minecraft:cave_air")
                || networkState.is("minecraft:void_air")
                || networkState.identifier().isEmpty()
                && networkState.bedrockProperties() == null && nativeState.blockId() == 0;
    }
}
