package ac.navro.proxy.prediction.state;

import ac.navro.proxy.prediction.collision.CollisionShapeEntry;
import ac.navro.proxy.common.data.NativeIds;
import ac.navro.proxy.prediction.engine.VelocityType;
import ac.navro.proxy.prediction.environment.FluidMovement;
import ac.navro.proxy.prediction.physics.MovementPhysics;

public final class GlidingState {
    private GlidingState() {}


    public static boolean filterInvalidState(final PredictionContext player) {


        if (MovementPhysics.usesLegacyMovement(player.wire.protocolVersion())
                || player.wire.protocolVersion() == 313) return false;
        if (!player.getFlagTracker().has("GLIDING")
                || !(player.onGround || player.vehicleData != null
                || player.hasEffect(NativeIds.Effect.LEVITATION))) {
            return false;
        }

        player.getFlagTracker().set("GLIDING", false);
        FluidMovement.updatePose(player);
        return true;
    }


    public static boolean finishTravel(final PredictionContext player, final boolean wasGliding,
                                       final boolean wasFlying) {
        if ((!MovementPhysics.usesLegacyMovement(player.wire.protocolVersion())
                && player.wire.protocolVersion() != 313)
                || !player.getFlagTracker().has("GLIDING")
                || !(wasFlying || wasGliding && player.onGround)) return false;
        player.getFlagTracker().set("GLIDING", false);
        FluidMovement.updatePose(player);
        return true;
    }
}
