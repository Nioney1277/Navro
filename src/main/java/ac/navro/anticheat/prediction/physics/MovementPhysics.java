package ac.navro.anticheat.prediction.physics;

import ac.navro.anticheat.prediction.fluid.FluidPrediction;
import ac.navro.anticheat.util.ClientFloatMath;
import ac.navro.anticheat.util.MathUtil;
import ac.navro.anticheat.util.VanillaTrigMath;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;
import org.cloudburstmc.math.vector.Vector3i;


public final class MovementPhysics {
    private static final float DEGREES_TO_RADIANS = Float.intBitsToFloat(0x3c8efa35);
    private static final float INPUT_EPSILON_SQUARED = Float.intBitsToFloat(0x38d1b717);
    private static final float DEFAULT_DAMPING = Float.intBitsToFloat(0x3f0bc6a9);
    private static final float RADIANS_TO_INDEX = Float.intBitsToFloat(0x4622f983);
    private static final float INDEX_TO_RADIANS = Float.intBitsToFloat(0x38c90fdb);
    private static final class LegacyTrig {
        private static final float[] SIN_TABLE = new float[65536];
        static {
            for (int i = 0; i < SIN_TABLE.length; i++) {
                SIN_TABLE[i] = ClientFloatMath.sinf((float) i * INDEX_TO_RADIANS);
            }
        }
    }

    private MovementPhysics() {}


    public static boolean usesLegacyMovement(int protocol) {
        return protocol == 282 || protocol == 291;
    }


    public static boolean usesNativeFluidTravel(int protocol) {
        return protocol == 291 || protocol == 313;
    }


    public static boolean usesNativeFluidArithmetic(int protocol) {
        return protocol == 291 || protocol == 313 || protocol == 332 || protocol == 340 || protocol == 354 || protocol == 361;
    }


    public static boolean usesNativeSwimmingJump(int protocol) {
        return protocol == 291 || protocol == 313 || protocol == 332 || protocol == 340 || protocol == 354 || protocol == 361;
    }


    public static boolean usesNativeGroundArithmetic(int protocol) {
        return protocol == 282 || protocol == 291 || protocol == 313 || protocol == 332 || protocol == 340 || protocol == 354 || protocol == 361;
    }


    public static boolean usesNativeGroundFinalization(int protocol) {
        return protocol == 313 || protocol == 332 || protocol == 340 || protocol == 354 || protocol == 361;
    }


    private static boolean usesSharedLegacyArithmetic(int protocol) {
        return protocol == 291 || protocol == 313;
    }


    public static boolean usesNativeGroundSpeed(int protocol) {
        return usesNativeGroundArithmetic(protocol) || protocol == 440 || protocol == 475;
    }


    public static boolean usesNativeGroundSpeedRounding(int protocol) {
        return protocol == 630 || protocol == 649 || protocol == 662 || protocol == 671 || protocol == 766;
    }

    public static Vector3i frictionPosition(int protocol, Vec3 position, Box box) {
        if (!usesNativeGroundArithmetic(protocol)) return GroundAirMovement.frictionPosition(position);
        return Vector3i.from(floor(position.x), floor(box.minY - 0.1F), floor(position.z));
    }

    public static float movementSpeed(int protocol, float speed, float friction, boolean soulSand) {
        return movementSpeed(protocol, speed, friction, soulSand, false);
    }

    public static float movementSpeed(int protocol, float speed, float friction, boolean soulSand, boolean soulSpeed) {
        if (usesNativeGroundSpeedRounding(protocol)) {
            return GroundAirMovement.movementSpeed(speed, friction, soulSand, soulSpeed, true);
        }
        if (!usesNativeGroundSpeed(protocol)


                || !usesNativeGroundArithmetic(protocol) && soulSand && !soulSpeed) {
            return GroundAirMovement.movementSpeed(speed, friction, soulSand, soulSpeed);
        }
        float damping = friction * 0.91F;
        float ratio = DEFAULT_DAMPING / damping;
        float squared = ratio * ratio;
        float cubed = squared * ratio;
        return cubed * speed;
    }

    public static float airSpeed(int protocol, boolean sprinting) {
        if (!usesNativeGroundArithmetic(protocol)) return GroundAirMovement.airSpeed(sprinting);
        return sprinting ? 0.02F + 0.006F : 0.02F;
    }


    public static float airSpeed(int protocol, boolean sprinting, boolean flying) {
        if (usesSharedLegacyArithmetic(protocol) && flying) return (sprinting ? 2.0F : 1.0F) * 0.05F;
        return airSpeed(protocol, sprinting);
    }


    public static Vec3 finishFlyingMovement(int protocol, Vec3 velocity, float entryY, boolean flying) {
        if (!usesSharedLegacyArithmetic(protocol) || !flying) return velocity;
        return new Vec3(velocity.x, entryY * 0.6F, velocity.z);
    }







    public static Vec3 moveRelativeFused(Vec3 velocity, Vec3 input, float speed, float yaw) {
        float squared = input.x * input.x;
        squared = Math.fma(input.y, input.y, squared);
        squared = Math.fma(input.z, input.z, squared);
        if (!(squared >= INPUT_EPSILON_SQUARED)) return velocity.clone();
        float length = (float) Math.sqrt(squared);
        float scale = speed / Math.max(length, 1.0F);
        float localX = scale * input.x;
        float localY = scale * input.y;
        float localZ = scale * input.z;
        float radians = yaw * DEGREES_TO_RADIANS;
        float sin = ClientFloatMath.sinf(radians);
        float cos = ClientFloatMath.cosf(radians);
        float zDelta = localX * sin;
        zDelta = Math.fma(localZ, cos, zDelta);
        float xWithSide = Math.fma(localX, cos, velocity.x);
        float x = Math.fma(-localZ, sin, xWithSide);
        return new Vec3(x, velocity.y + localY, velocity.z + zDelta);
    }


    public static Vec3 moveRelativeSequential(Vec3 velocity, Vec3 input, float speed, float yaw) {
        float squared = input.x * input.x;
        squared = squared + input.y * input.y;
        squared = squared + input.z * input.z;
        if (!(squared >= INPUT_EPSILON_SQUARED)) return velocity.clone();
        float length = (float) Math.sqrt(squared);
        float scale = speed / Math.max(length, 1.0F);
        float localX = scale * input.x;
        float localZ = scale * input.z;
        float radians = yaw * DEGREES_TO_RADIANS;
        float sin = ClientFloatMath.sinf(radians);
        float cos = ClientFloatMath.cosf(radians);
        float y = velocity.y + scale * input.y;
        float x = velocity.x + localX * cos;
        x = x - localZ * sin;
        float zDelta = localX * sin;
        zDelta = zDelta + localZ * cos;
        return new Vec3(x, y, velocity.z + zDelta);
    }


    public static boolean usesNativeRelativeMovement(int protocol) {
        return usesNativeGroundArithmetic(protocol) || protocol == 408;
    }

    public static Vec3 moveRelative(int protocol, Vec3 velocity, Vec3 input, float speed, float yaw) {
        if (!usesNativeRelativeMovement(protocol)) return velocity.add(MathUtil.getInputVector(input, speed, yaw));
        float xSquared = input.x * input.x;
        float ySquared = input.y * input.y;
        float zSquared = input.z * input.z;
        float squared = ySquared + xSquared;
        squared = squared + zSquared;
        if (protocol == 408 ? !(squared >= INPUT_EPSILON_SQUARED)
                : squared < INPUT_EPSILON_SQUARED) return velocity.clone();
        float length = (float) Math.sqrt(squared);
        if (length < 1.0F) length = 1.0F;
        float scale = speed / length;
        float localZ = scale * input.z;
        float localX = scale * input.x;
        float radians = DEGREES_TO_RADIANS * yaw;
        float sin = ClientFloatMath.sinf(radians);
        float cos = ClientFloatMath.cosf(radians);
        float x = protocol == 408
                ? (cos * localX + velocity.x) - sin * localZ
                : cos * localX - sin * localZ;
        float z = cos * localZ + sin * localX;
        float y = scale * input.y;
        y = velocity.y + y;
        if (protocol != 408) x = x + velocity.x;
        z = z + velocity.z;
        return new Vec3(x, y, z);
    }

    public static Vec3 jumpFromGround(int protocol, Vec3 velocity, Integer boost, boolean sprinting, float yaw) {
        return jumpFromGround(protocol, velocity, boost, sprinting, yaw, 1.0F);
    }


    public static boolean usesNativeJumpBoostArithmetic(int protocol) {
        return protocol == 630 || protocol == 649 || protocol == 662 || protocol == 671 || protocol == 685 || protocol == 766;
    }






    public static float jumpBoostPower(int protocol, Integer boost) {
        if (boost == null) return 0.0F;
        if (usesNativeJumpBoostArithmetic(protocol)) return boost * 0.1F + 0.1F;
        return 0.1F * (boost + 1.0F);
    }

    public static Vec3 jumpFromGround(int protocol, Vec3 velocity, Integer boost, boolean sprinting,
                                      float yaw, float blockJumpFactor) {
        if (!usesNativeGroundArithmetic(protocol)) return GroundAirMovement.jump(velocity, false, true, true,
                0, blockJumpFactor, boost, sprinting, yaw);
        float y = 0.42F;
        if (boost != null) y = 0.1F * (boost + 1) + y;
        float x = velocity.x;
        float z = velocity.z;
        if (sprinting) {
            float radians = DEGREES_TO_RADIANS * yaw;
            float sin = LegacyTrig.SIN_TABLE[((int) (radians * RADIANS_TO_INDEX)) & 65535];
            float cos = LegacyTrig.SIN_TABLE[((int) (radians * RADIANS_TO_INDEX + 16384.0F)) & 65535];
            x = x - sin * 0.2F;
            z = z + cos * 0.2F;
        }
        return new Vec3(x, y, z);
    }

    public static Vec3 finalizeMovement(int protocol, Vec3 velocity, Integer levitation,
                                         float gravityDelta, float slipperiness) {
        if (!usesLegacyMovement(protocol)) return GroundAirMovement.finalizeMovement(velocity, levitation, gravityDelta, slipperiness);
        float y;
        if (levitation != null) {
            float target = (levitation + 1) * 0.05F;
            y = (target - velocity.y) * 0.2F;
            y = y + velocity.y;
        } else {
            y = velocity.y + gravityDelta;
        }
        y = y * 0.98F;
        float horizontal = slipperiness * 0.91F;
        return new Vec3(velocity.x * horizontal, y, velocity.z * horizontal);
    }

    public static float swimTargetY(int protocol, float pitch) {
        if (!usesNativeFluidTravel(protocol)) return MathUtil.getRotationVector(pitch, 0).y;
        float radians = -(pitch * DEGREES_TO_RADIANS);
        return tableSin(protocol, radians);
    }

    public static float swimTargetY(int protocol, float previousPitch, float pitch) {
        return swimTargetY(protocol, usesNativeFluidTravel(protocol)
                ? unwrapRotation(protocol, previousPitch, pitch) : pitch);
    }


    public static float unwrapRotation(int protocol, float previous, float current) {
        float remainder = (current - previous + 180.0F) % 360.0F;
        if (remainder < 0.0F) remainder = remainder + 360.0F;
        return usesSharedLegacyArithmetic(protocol) ? previous + (remainder - 180.0F)
                : previous + remainder - 180.0F;
    }

    public static float tableSin(int protocol, float radians) {
        return usesSharedLegacyArithmetic(protocol)
                ? LegacyTrig.SIN_TABLE[((int) (radians * RADIANS_TO_INDEX)) & 65535]
                : VanillaTrigMath.sin(radians);
    }

    public static float tableCos(int protocol, float radians) {
        return usesSharedLegacyArithmetic(protocol)
                ? LegacyTrig.SIN_TABLE[((int) (radians * RADIANS_TO_INDEX + 16384.0F)) & 65535]
                : VanillaTrigMath.cos(radians);
    }

    public static Vec3 viewVector(int protocol, float pitch, float yaw) {
        if (!usesSharedLegacyArithmetic(protocol)) return MathUtil.getRotationVector(pitch, yaw);

        float shiftedYaw = -(yaw * DEGREES_TO_RADIANS) - Float.intBitsToFloat(0x40490fdb);
        float negativePitch = -(pitch * DEGREES_TO_RADIANS);
        float horizontal = -tableCos(protocol, negativePitch);
        return new Vec3(tableSin(protocol, shiftedYaw) * horizontal,
                tableSin(protocol, negativePitch), tableCos(protocol, shiftedYaw) * horizontal);
    }

    public static FluidPrediction.WaterParameters waterParameters(int protocol, int depthLevel, boolean onGround,
                                                   float movementSpeed, float underwaterSpeed,
                                                   float swimMultiplier, boolean sprinting,
                                                   float waterDrag) {
        if (!usesNativeFluidArithmetic(protocol)) return FluidPrediction.waterParameters(depthLevel, onGround,
                movementSpeed, underwaterSpeed, swimMultiplier, sprinting, waterDrag);
        float depth = Math.min(Math.max(depthLevel, 0), 3);
        float strength = underwaterSpeed;
        float baseDrag = sprinting ? 0.9F : waterDrag;
        float drag = baseDrag;
        if (swimMultiplier > 1.0F) {
            float ratio = depth / 3.0F;
            float factor = ratio * 0.3F;
            factor = factor + 0.7F;
            strength = swimMultiplier * underwaterSpeed;
            strength = strength * factor;
        } else {
            if (!onGround) depth = depth * 0.5F;
            if (depth > 0.0F) {
                float delta = movementSpeed - underwaterSpeed;
                delta = delta * depth;
                delta = delta / 3.0F;
                strength = delta + underwaterSpeed;
                delta = DEFAULT_DAMPING - baseDrag;
                delta = delta * depth;
                delta = delta / 3.0F;
                drag = delta + baseDrag;
            }
        }
        return new FluidPrediction.WaterParameters(strength, depth / 3.0F, drag);
    }

    public static Vec3 finalizeWater(int protocol, Vec3 velocity, float horizontalDrag, boolean swimming) {
        return finalizeWater(protocol, velocity, horizontalDrag, swimming, null, -0.005F);
    }

    public static Vec3 finalizeWater(int protocol, Vec3 velocity, float horizontalDrag, boolean swimming,
                                     Integer levitation, float gravityDelta) {
        if (!usesNativeFluidArithmetic(protocol)) {
            Vec3 next = velocity.multiply(horizontalDrag, 0.8F, horizontalDrag);
            if (levitation != null) {
                float target = (levitation + 1) * 0.05F;
                next.y += (target - next.y) * 0.2F;
            } else if (!swimming && gravityDelta != 0) next.y += gravityDelta;
            return next;
        }
        float x = velocity.x * horizontalDrag;
        float y = velocity.y * 0.8F;
        float z = velocity.z * horizontalDrag;
        if (!swimming) y = y + -0.005F;
        return new Vec3(x, y, z);
    }

    public static float lavaSpeed(int protocol, float attribute) {
        return usesNativeFluidArithmetic(protocol) ? 0.02F : attribute;
    }

    public static Vec3 finalizeLava(int protocol, Vec3 velocity) {
        return finalizeLava(protocol, velocity, -0.02F);
    }

    public static Vec3 finalizeLava(int protocol, Vec3 velocity, float gravityDelta) {
        if (!usesNativeFluidArithmetic(protocol)) {
            Vec3 next = velocity.multiply(0.5F);
            if (gravityDelta != 0) next.y += gravityDelta;
            return next;
        }
        return new Vec3(velocity.x * 0.5F, velocity.y * 0.5F + -0.02F,
                velocity.z * 0.5F);
    }

    private static int floor(float value) {
        int integer = (int) value;
        return value < integer ? integer - 1 : integer;
    }
}
