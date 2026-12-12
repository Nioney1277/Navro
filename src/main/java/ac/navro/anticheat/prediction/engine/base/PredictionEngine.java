package ac.navro.anticheat.prediction.engine.base;

import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.prediction.block.ClimbableBlockPhysics;
import ac.navro.anticheat.prediction.physics.MovementPhysics;
import ac.navro.anticheat.util.math.Vec3;

public abstract class PredictionEngine {
    protected final PlayerSimulation player;

    protected PredictionEngine(PlayerSimulation player) {
        this.player = player;
    }

    public abstract Vec3 travel(Vec3 vec3);

    public abstract void finalizeMovement();

    protected final Vec3 moveRelative(Vec3 delta, float f) {
        return MovementPhysics.moveRelative(
                player.livePlayer.protocolVersion(), delta, player.input, f, player.yaw);
    }

    protected final Vec3 applyClimbingSpeed(final Vec3 motion) {
        return ClimbableBlockPhysics.clampDownwardMovement(player, motion);
    }
}
