package ac.navro.anticheat.prediction.physics;

import ac.navro.anticheat.util.MathUtil;
import ac.navro.anticheat.util.math.Vec3;

public final class GroundAirMovement {
    private GroundAirMovement() {}

    public static Vec3 travel(Vec3 velocity, Vec3 input, float baseSpeed,
                               float slipperiness, boolean onGround,
                               boolean sprinting, boolean soulSand,
                               boolean soulSpeed, float yaw) {
        float speed = onGround
                ? GroundAirMovement.movementSpeed(baseSpeed, slipperiness, soulSand, soulSpeed)
                : GroundAirMovement.airSpeed(sprinting);
        return velocity.add(MathUtil.getInputVector(input, speed, yaw));
    }


    public static Vec3 travel(int protocol, Vec3 velocity, Vec3 input, float baseSpeed,
                               float slipperiness, boolean onGround,
                               boolean sprinting, boolean soulSand,
                               boolean soulSpeed, float yaw) {
        float speed = onGround
                ? MovementPhysics.movementSpeed(protocol, baseSpeed, slipperiness, soulSand, soulSpeed)
                : MovementPhysics.airSpeed(protocol, sprinting);
        return MovementPhysics.moveRelative(protocol, velocity, input, speed, yaw);
    }

    public static Vec3 jump(Vec3 velocity, boolean flying, boolean onGround,
                            boolean startJumping, int climbJumpDelay,
                            float blockJumpFactor, Integer jumpBoostAmplifier,
                            boolean sprinting, float yaw) {
        if (flying || !onGround || !startJumping || climbJumpDelay != 0) return velocity;
        float jumpBoost = jumpBoostAmplifier == null
                ? 0.0F : 0.1F * (jumpBoostAmplifier + 1.0F);
        float jumpPower = 0.42F * blockJumpFactor + jumpBoost;
        if (jumpPower <= 1.0E-5F) return velocity;
        Vec3 result = new Vec3(velocity.x, Math.max(jumpPower, velocity.y), velocity.z);
        return sprinting ? JumpPhysics.applySprintJump(result, yaw) : result;
    }


    public static Vec3 jump(int protocol, Vec3 velocity, boolean flying, boolean onGround,
                            boolean startJumping, int climbJumpDelay,
                            float blockJumpFactor, Integer jumpBoostAmplifier,
                            boolean sprinting, float yaw) {
        if (!MovementPhysics.usesNativeJumpBoostArithmetic(protocol)) {
            return jump(velocity, flying, onGround, startJumping, climbJumpDelay,
                    blockJumpFactor, jumpBoostAmplifier, sprinting, yaw);
        }
        if (flying || !onGround || !startJumping || climbJumpDelay != 0) return velocity;
        float jumpBoost = MovementPhysics.jumpBoostPower(protocol, jumpBoostAmplifier);
        float jumpPower = 0.42F * blockJumpFactor + jumpBoost;
        if (jumpPower <= 1.0E-5F) return velocity;
        Vec3 result = new Vec3(velocity.x, Math.max(jumpPower, velocity.y), velocity.z);
        return sprinting ? JumpPhysics.applySprintJump(result, yaw) : result;
    }


    public static Vec3 finalizeMovement(Vec3 velocity, Integer levitationAmplifier,
                                        float gravityDelta, float slipperiness) {
        Vec3 next = velocity;
        if (levitationAmplifier != null) {
            float target = 0.05F * (levitationAmplifier + 1);
            next = new Vec3(next.x, next.y + (target - next.y) * 0.2F, next.z);
        } else {
            next = new Vec3(next.x, next.y + gravityDelta, next.z);
        }
        next = new Vec3(next.x, next.y * 0.98F, next.z);
        float horizontal = slipperiness * 0.91F;
        return next.multiply(horizontal, 1.0F, horizontal);
    }





    public static Vec3 finalizeMovement(Vec3 velocity, Integer levitationAmplifier,
                                        float gravityDelta, float slipperiness,
                                        boolean hasGravity, boolean fallThrough,
                                        float frictionModifier) {
        float y = velocity.y;
        if (levitationAmplifier != null) {
            float target = (levitationAmplifier + 1) * 0.05F;
            y = (target - y) * 0.2F + y;
        } else if (hasGravity && !fallThrough) {
            y = y + gravityDelta;
        }
        if (hasGravity) y = y * 0.98F;
        float horizontal = frictionModifier * (slipperiness * 0.91F);
        return new Vec3(velocity.x * horizontal, y, velocity.z * horizontal);
    }

    private static final float SLOW_BLOCK_MULTIPLIER = 1.225F;
    private static final float FRICTION_SCALE = 0.91F;
    private static final float DEFAULT_DAMPING = 0.54600006F;


    public static float movementSpeed(float speed, float friction,
                                      boolean soulSand, boolean soulSpeed) {
        return movementSpeed(speed, friction, soulSand, soulSpeed, false);
    }


    static float movementSpeed(float speed, float friction,
                               boolean soulSand, boolean soulSpeed, boolean speedBeforeLastRatio) {
        float adjusted = friction;
        if (soulSand && !soulSpeed) adjusted *= SLOW_BLOCK_MULTIPLIER;
        float damping = adjusted * FRICTION_SCALE;
        if (damping == 0.0F) damping = DEFAULT_DAMPING;
        float ratio = DEFAULT_DAMPING / damping;
        float squared = ratio * ratio;
        if (speedBeforeLastRatio) return (squared * speed) * ratio;
        float cubed = squared * ratio;
        return speed * cubed;
    }

    public static float airSpeed(boolean sprinting) {
        return sprinting ? 0.02F * (1.0F + 0.3F) : 0.02F;
    }

    public static Vec3 applyGravity(Vec3 velocity, float gravity) {
        return new Vec3(velocity.x, velocity.y + gravity, velocity.z);
    }

    public static Vec3 applyDrag(Vec3 velocity, float slipperiness) {
        float horizontal = slipperiness * 0.91F;
        return velocity.multiply(horizontal, 0.98F, horizontal);
    }

    public static org.cloudburstmc.math.vector.Vector3i frictionPosition(Vec3 position) {
        return org.cloudburstmc.math.vector.Vector3i.from(floor(position.x), floor(position.y - 0.1F), floor(position.z));
    }

    private static int floor(float value) {
        final int truncated = (int) value;
        return value < truncated ? truncated - 1 : truncated;
    }

}
