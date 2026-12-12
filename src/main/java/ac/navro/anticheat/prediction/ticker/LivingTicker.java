package ac.navro.anticheat.prediction.ticker;

import ac.navro.anticheat.collision.ScaffoldingCollision;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.prediction.block.ClimbableBlockPhysics;
import ac.navro.anticheat.prediction.engine.base.PredictionEngine;
import ac.navro.anticheat.prediction.engine.impl.GlidingPredictionEngine;
import ac.navro.anticheat.prediction.engine.impl.GroundAndAirPredictionEngine;
import ac.navro.anticheat.prediction.engine.impl.fluid.LavaPredictionEngine;
import ac.navro.anticheat.prediction.engine.impl.fluid.WaterPredictionEngine;
import ac.navro.anticheat.prediction.physics.MovementPhysics;
import ac.navro.anticheat.prediction.physics.RiptidePhysics;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;

import java.util.List;

public class LivingTicker extends EntityTicker {
    public LivingTicker(PlayerSimulation player) {
        super(player);
    }

    @Override
    public void tick() {
        super.tick();

        player.velocity = RiptidePhysics.applyImpulse(player, player.velocity);

        this.aiStep();
    }

    public void aiStep() {



        if (!MovementPhysics.usesLegacyMovement(player.livePlayer.protocolVersion())) {
            player.velocity.x = Math.abs(player.velocity.x) < 1.0E-8 ? 0 : player.velocity.x;
            player.velocity.y = Math.abs(player.velocity.y) < 1.0E-8 ? 0 : player.velocity.y;
            player.velocity.z = Math.abs(player.velocity.z) < 1.0E-8 ? 0 : player.velocity.z;
        }

        this.applyInput();

        player.velocity = ScaffoldingCollision.applyAcceptedDescend(player, player.velocity);
        if (player.livePlayer.protocolVersion() != 313)
            ClimbableBlockPhysics.recordAcceptedJump(player);

        final Vec3 beforeJump = player.velocity;
        player.velocity = player.jump(beforeJump);
        ClimbableBlockPhysics.recordAcceptedJump(player, beforeJump, player.velocity);

        player.cachedOnPos = null;

        Box oldBox = player.boundingBox.clone();

        this.travelRidden();

        this.applyEffectsFromBlocks();

        if (player.autoSpinAttackTicks > 0) {
            --player.autoSpinAttackTicks;
            this.checkAutoSpinAttack(oldBox, player.boundingBox);
        }

        ClimbableBlockPhysics.refreshFlags(player);
    }

    protected final void checkAutoSpinAttack(Box aABB, Box aABB2) {
        Box aABB3 = aABB.union(aABB2);

        List<ac.navro.anticheat.compensated.cache.entity.EntityCache> list =
                player.compensatedWorld.getEntities().values().stream().toList();
        if (!list.isEmpty()) {
            for (ac.navro.anticheat.compensated.cache.entity.EntityCache entity : list) {
                if (entity.getCurrent() == null) {
                    continue;
                }

                if (!entity.getCurrent().getBoundingBox().intersects(aABB3)) {
                    continue;
                }

                player.dirtySpinStop = true;

                break;
            }
        } else if (player.horizontalCollision) {
            player.stopRiptide();
        }

        if (player.autoSpinAttackTicks <= 0) {
            player.stopRiptide();
        }
    }

    protected void travelRidden() {

        this.travel();
    }

    public void applyInput() {
        player.input = player.input.multiply(0.98F);
    }

    protected void travel() {

        if (ac.navro.anticheat.prediction.fluid.FluidMovement.travelInLava(player)
                || ac.navro.anticheat.prediction.fluid.FluidMovement.travelInWater(player)) {
            this.travelInFluid();
        } else if (player.getFlagTracker().has("GLIDING")) {

            player.velocity = new GlidingPredictionEngine(player).travel(player.velocity);
            this.doSelfMove(player.velocity.clone());
        } else {
            travelInAir();
        }
    }

    private void travelInAir() {
        final PredictionEngine engine = new GroundAndAirPredictionEngine(player);

        player.velocity = engine.travel(player.velocity);

        this.doSelfMove(player.velocity.clone());
        engine.finalizeMovement();
    }

    private void travelInFluid() {
        float d = player.position.y;
        final PredictionEngine engine;
        if (ac.navro.anticheat.prediction.fluid.FluidMovement.travelInLava(player)) {
            engine = new LavaPredictionEngine(player);
        } else {
            engine = new WaterPredictionEngine(player);
        }

        player.velocity = engine.travel(player.velocity);

        this.doSelfMove(player.velocity.clone());
        engine.finalizeMovement();

        Vec3 vec33 = player.velocity;
        if (player.horizontalCollision
                && player.doesNotCollide(
                        vec33.x, vec33.y + 0.6f - player.position.y + d, vec33.z)) {
            player.velocity.y = 0.3F;
        }
    }
}
