package ac.navro.anticheat.check.impl.prediction;

import ac.navro.anticheat.check.api.annotations.CheckInfo;
import ac.navro.anticheat.check.api.impl.OffsetHandlerCheck;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.data.MovementState;
import ac.navro.anticheat.util.math.Vec3;
import java.util.function.BooleanSupplier;

@CheckInfo(name = "Prediction")
public class Prediction extends OffsetHandlerCheck {
    private final Phase phase;
    private final GroundSpoof groundSpoof;
    private final NoSlow noSlow;
    private final Velocity velocity;
    private final Collisions collisions;
    private final Horizontal horizonal;
    private final Vertical vertical;

    public Prediction(NavroPlayer player, MovementState sample) {
        super(player,sample);

        this.phase = new Phase(player,sample);
        this.groundSpoof = new GroundSpoof(player,sample);
        this.noSlow = new NoSlow(player,sample);
        this.velocity = new Velocity(player,sample);
        this.collisions = new Collisions(player,sample);
        this.horizonal = new Horizontal(player,sample);
        this.vertical = new Vertical(player,sample);
    }

    @Override
    public void onPredictionComplete(float offset) {

        if (!isEnabled() || sample.tick < 10 || offset < sample.getMaxOffset()) {
            return;
        }

        if (!shouldDoFail() || offset < sample.alertThreshold) {

            sample.getTeleportUtil().rewind(sample.tick);
            return;
        }

        if (sample instanceof ac.navro.anticheat.player.PlayerSimulation context
                && context.missingInputResidual >= sample.getMaxOffset()) {
            fail("o: " + context.missingInputResidual + ", no legal input matches reported movement");
            sample.getTeleportUtil().rewind(sample.tick);
            return;
        }

        Vec3 actual = sample.unvalidatedPosition.subtract(sample.prevUnvalidatedPosition);
        Vec3 predicted = sample.position.subtract(sample.prevUnvalidatedPosition);
        routeChecks(() -> phase.check(offset), () -> groundSpoof.check(offset),
                () -> noSlow.check(offset, actual, predicted), () -> velocity.check(offset),
                () -> {
                    collisions.check(offset);
                    horizonal.check(offset, actual, predicted);
                    vertical.check(offset, actual, predicted);
                });
        sample.getTeleportUtil().rewind(sample.tick);
    }


    static void routeChecks(final BooleanSupplier phase, final BooleanSupplier groundSpoof,
                            final BooleanSupplier noSlow, final BooleanSupplier velocity,
                            final Runnable genericChecks) {


        if (phase.getAsBoolean() || groundSpoof.getAsBoolean()
                || noSlow.getAsBoolean() || velocity.getAsBoolean()) {
            return;
        }
        genericChecks.run();
    }

    public boolean shouldDoFail() {
        return sample.tickSinceBlockResync <= 0 && !sample.insideUnloadedChunk && !sample.getTeleportUtil().isTeleporting() && sample.sinceLoadingScreen > 5
                && sample.compensatedWorld.isChunkLoadedAt(sample.position.x, sample.position.z);
    }

}
