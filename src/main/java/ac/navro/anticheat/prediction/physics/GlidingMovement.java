package ac.navro.anticheat.prediction.physics;

import ac.navro.anticheat.data.NativeIds;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.prediction.fluid.FluidMovement;

import ac.navro.anticheat.util.MathUtil;
import ac.navro.anticheat.util.VanillaTrigMath;
import ac.navro.anticheat.util.math.Vec3;

public final class GlidingMovement {
    private static final float PI = (float) Math.PI, LOOK_LENGTH_SCALE = 0.4F, LIFT_FACTOR = 0.75F;
    private static final float FALL_CONVERSION = -0.1F, DIVE_CONVERSION = 0.04F, DIVE_VERTICAL_FACTOR = 3.2F;
    private static final float STEERING_FACTOR = 0.1F, BOOST_TARGET_SPEED = 1.5F, BOOST_BLEND = 0.5F;
    private static final float BOOST_FORWARD = 0.1F, HORIZONTAL_DRAG = 0.99F, VERTICAL_DRAG = 0.98F;
    private GlidingMovement() {}

    public static Vec3 travel(Vec3 movement, float previousPitch, float pitch, float previousYaw,
                              float yaw, float gravity, int glideBoostTicks) {
        float unwrappedPitch = unwrap(previousPitch, pitch), unwrappedYaw = unwrap(previousYaw, yaw);
        float pitchRadians = unwrappedPitch * MathUtil.DEGREE_TO_RAD;
        float negativePitchRadians = unwrappedPitch * -MathUtil.DEGREE_TO_RAD;
        float shiftedYawRadians = unwrappedYaw * -MathUtil.DEGREE_TO_RAD - PI;
        float negativePitchCos = -VanillaTrigMath.cos(negativePitchRadians);
        Vec3 look = new Vec3(negativePitchCos * VanillaTrigMath.sin(shiftedYawRadians),
                VanillaTrigMath.sin(negativePitchRadians), negativePitchCos * VanillaTrigMath.cos(shiftedYawRadians));
        Vec3 velocity = movement.clone();
        float horizontalLook = (float)Math.sqrt(look.x*look.x + look.z*look.z);
        float horizontalSpeed = (float)Math.sqrt(velocity.x*velocity.x + velocity.z*velocity.z);
        float lookLength = (float)Math.sqrt(look.x*look.x + look.y*look.y + look.z*look.z);
        float pitchCos = VanillaTrigMath.cos(pitchRadians);
        float liftShape = pitchCos*pitchCos*Math.min(1.0F, lookLength/LOOK_LENGTH_SCALE);
        velocity.y += gravity * (LIFT_FACTOR*liftShape - 1.0F);
        if (velocity.y < 0 && horizontalLook > 0) {
            float converted=velocity.y*FALL_CONVERSION*liftShape;
            velocity.x += look.x*converted/horizontalLook; velocity.y += converted; velocity.z += look.z*converted/horizontalLook;
        }
        if (pitchRadians < 0 && horizontalLook > 0) {
            float converted=horizontalSpeed * -VanillaTrigMath.sin(pitchRadians) * DIVE_CONVERSION;
            velocity.x -= look.x*converted/horizontalLook; velocity.y += converted*DIVE_VERTICAL_FACTOR; velocity.z -= look.z*converted/horizontalLook;
        }
        if (horizontalLook > 0) {
            velocity.x += (look.x/horizontalLook*horizontalSpeed - velocity.x)*STEERING_FACTOR;
            velocity.z += (look.z/horizontalLook*horizontalSpeed - velocity.z)*STEERING_FACTOR;
        }
        if (glideBoostTicks > 0) {
            velocity.x += (look.x*BOOST_TARGET_SPEED-velocity.x)*BOOST_BLEND + look.x*BOOST_FORWARD;
            velocity.y += (look.y*BOOST_TARGET_SPEED-velocity.y)*BOOST_BLEND + look.y*BOOST_FORWARD;
            velocity.z += (look.z*BOOST_TARGET_SPEED-velocity.z)*BOOST_BLEND + look.z*BOOST_FORWARD;
        }
        return velocity.multiply(HORIZONTAL_DRAG, VERTICAL_DRAG, HORIZONTAL_DRAG);
    }






    public static Vec3 travel(int protocol, Vec3 movement, float previousPitch, float pitch,
                              float previousYaw, float yaw, float gravity, int glideBoostTicks) {
        return travel(protocol, movement, previousPitch, pitch, previousYaw, yaw, gravity,
                glideBoostTicks, gravity == 0.01F);
    }


    public static Vec3 travel(int protocol, Vec3 movement, float previousPitch, float pitch,
                              float previousYaw, float yaw, float gravity, int glideBoostTicks,
                              boolean slowFalling) {
        if (protocol != 291 && protocol != 313) {
            return travel(movement, previousPitch, pitch, previousYaw, yaw, gravity, glideBoostTicks);
        }
        Vec3 look = MovementPhysics.viewVector(protocol, MovementPhysics.unwrapRotation(protocol, previousPitch, pitch),
                MovementPhysics.unwrapRotation(protocol, previousYaw, yaw));
        float pitchRadians = pitch * Float.intBitsToFloat(0x3c8efa35);
        float horizontalLook = (float) Math.sqrt(look.z * look.z + look.x * look.x);
        float horizontalSpeed = (float) Math.sqrt(movement.z * movement.z + movement.x * movement.x);
        float lookLength = (float) Math.sqrt((look.y * look.y + look.x * look.x) + look.z * look.z);
        float pitchCos = MovementPhysics.tableCos(protocol, pitchRadians);
        float liftShape = (pitchCos * pitchCos) * Math.min(1.0F, lookLength * 2.5F);
        float x = movement.x;
        float y = protocol == 313
                ? movement.y + (liftShape * 0.75F + -1.0F) * (slowFalling ? 0.01F : 0.08F)
                : (movement.y + -0.08F) + liftShape * 0.06F;
        float z = movement.z;
        if (horizontalLook > 0.0F && y < 0.0F) {
            float converted = (liftShape * -0.1F) * y;
            x = x + (look.x * converted) / horizontalLook;
            y = y + converted;
            z = z + (look.z * converted) / horizontalLook;
        }

        if (pitchRadians < 0.0F) {
            float sineSpeed = MovementPhysics.tableSin(protocol, pitchRadians) * horizontalSpeed;
            float converted = sineSpeed * 0.04F;
            x = x + (look.x * converted) / horizontalLook;
            y = y + sineSpeed * -0.128F;
            z = z + (converted * look.z) / horizontalLook;
        }
        if (horizontalLook > 0.0F) {
            x = x + ((look.x / horizontalLook) * horizontalSpeed - x) * 0.1F;
            z = z + ((look.z / horizontalLook) * horizontalSpeed - z) * 0.1F;
        }


        return new Vec3(x * 0.99F, y * 0.98F, z * 0.99F);
    }


    public static Vec3 fireworkBoost(int protocol, Vec3 movement, float previousPitch,
                                     float pitch, float previousYaw, float yaw) {
        boolean legacy = protocol == 291;
        Vec3 look = legacy
                ? MovementPhysics.viewVector(protocol, MovementPhysics.unwrapRotation(protocol, previousPitch, pitch),
                    MovementPhysics.unwrapRotation(protocol, previousYaw, yaw))
                : MathUtil.getRotationVector(unwrap(previousPitch, pitch),
                    unwrap(previousYaw, yaw));
        if (!legacy) {
            return new Vec3(movement.x + ((look.x * 1.5F - movement.x) * 0.5F + look.x * 0.1F),
                    movement.y + ((look.y * 1.5F - movement.y) * 0.5F + look.y * 0.1F),
                    movement.z + ((look.z * 1.5F - movement.z) * 0.5F + look.z * 0.1F));
        }
        float x = (movement.x + look.x * 0.1F) + (look.x * 1.5F - movement.x) * 0.5F;
        float y = ((look.y * 1.5F - movement.y) * 0.5F + look.y * 0.1F) + movement.y;
        float z = ((look.z * 1.5F - movement.z) * 0.5F + look.z * 0.1F) + movement.z;
        return new Vec3(x, y, z);
    }

    private static float unwrap(float previous, float current) {
        float remainder=(current-previous+180.0F)%360.0F;
        if (remainder < 0) remainder += 360.0F;
        return previous + remainder - 180.0F;
    }



    public static boolean filterInvalidState(final PlayerSimulation player) {


        if ((player.livePlayer.protocolVersion() == 291)
                || player.livePlayer.protocolVersion() == 313) return false;
        if (!player.getFlagTracker().has("GLIDING")
                || !(player.onGround
                        || player.vehicleData != null
                        || player.hasEffect(NativeIds.Effect.LEVITATION))) {
            return false;
        }

        player.getFlagTracker().set("GLIDING", false);
        FluidMovement.updatePose(player);
        return true;
    }


    public static boolean finishTravel(
            final PlayerSimulation player, final boolean wasGliding, final boolean wasFlying) {
        if ((player.livePlayer.protocolVersion() != 291
                        && player.livePlayer.protocolVersion() != 313)
                || !player.getFlagTracker().has("GLIDING")
                || !(wasFlying || wasGliding && player.onGround)) return false;
        player.getFlagTracker().set("GLIDING", false);
        FluidMovement.updatePose(player);
        return true;
    }

}
