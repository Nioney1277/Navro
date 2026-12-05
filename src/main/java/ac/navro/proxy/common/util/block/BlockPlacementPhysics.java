package ac.navro.proxy.common.util.block;

import ac.navro.proxy.prediction.compensated.world.base.CompensatedWorld;
import ac.navro.proxy.common.data.block.NativePlacementProperties;
import ac.navro.proxy.common.data.block.NetworkBlockState;
import org.cloudburstmc.math.vector.Vector3i;

public final class BlockPlacementPhysics {
    private BlockPlacementPhysics() { }

    public static boolean isAirOrLiquid(int id) {
        return id == 0 || id == 8 || id == 9 || id == 10 || id == 11;
    }

    public static Vector3i target(Vector3i clickedPosition, int face, NetworkBlockState clickedBlock) {
        return target(clickedPosition, face, NativePlacementProperties.canBeReplaced(clickedBlock));
    }

    public static void predict(CompensatedWorld world, Vector3i clickedPosition, int face,
                               NetworkBlockState clickedBlock, int placedLegacyFullId) {
        world.predictLocalBlock(target(clickedPosition, face, clickedBlock), 0, placedLegacyFullId);
    }

    public static Vector3i target(Vector3i clickedPosition, int face, boolean clickedCanBeReplaced) {
        return clickedCanBeReplaced ? clickedPosition : BlockUtil.getBlockPosition(clickedPosition, face);
    }

    public static void predict(CompensatedWorld world, Vector3i clickedPosition, int face,
                               boolean clickedCanBeReplaced, int placedLegacyFullId) {
        world.predictLocalBlock(target(clickedPosition, face, clickedCanBeReplaced), 0, placedLegacyFullId);
    }
}
