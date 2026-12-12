package ac.navro.anticheat.prediction.input;

import ac.navro.anticheat.data.input.PacketVector2;
import ac.navro.anticheat.util.MathUtil;
import ac.navro.anticheat.util.math.Vec3;
import ac.navro.proxy.network.protocol.BedrockProtocolCapabilities;

import org.cloudburstmc.protocol.bedrock.data.InputMode;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;

import java.util.Set;

public final class InputMath {
    private InputMath() {}

    public static boolean trustedDigitalDevice(int deviceOs) {
        return deviceOs > 0 && deviceOs != 1 && deviceOs != 2 && deviceOs != 4 && deviceOs != 14;
    }

    public static Vec3 legacyDirection(Set<PlayerAuthInputData> flags) {
        boolean forward =
                flags.contains(PlayerAuthInputData.UP)
                        || flags.contains(PlayerAuthInputData.UP_LEFT)
                        || flags.contains(PlayerAuthInputData.UP_RIGHT);
        boolean backward =
                flags.contains(PlayerAuthInputData.DOWN)
                        || flags.contains(PlayerAuthInputData.DOWN_LEFT)
                        || flags.contains(PlayerAuthInputData.DOWN_RIGHT);
        boolean left =
                flags.contains(PlayerAuthInputData.LEFT)
                        || flags.contains(PlayerAuthInputData.UP_LEFT)
                        || flags.contains(PlayerAuthInputData.DOWN_LEFT);
        boolean right =
                flags.contains(PlayerAuthInputData.RIGHT)
                        || flags.contains(PlayerAuthInputData.UP_RIGHT)
                        || flags.contains(PlayerAuthInputData.DOWN_RIGHT);
        return bounded(
                new Vec3(
                        (left ? 1 : 0) - (right ? 1 : 0),
                        0,
                        (forward ? 1 : 0) - (backward ? 1 : 0)));
    }

    public static Vec3 bounded(Vec3 input) {
        if (!Float.isFinite(input.x) || !Float.isFinite(input.z)) return Vec3.ZERO.clone();
        float x = MathUtil.clamp(input.x, -1, 1), z = MathUtil.clamp(input.z, -1, 1);
        float length = (float) Math.sqrt(x * x + z * z);
        return length > 1 ? new Vec3(x / length, 0, z / length) : new Vec3(x, 0, z);
    }

    public enum Source {
        RAW,
        ANALOG,
        MOTION,
        NONE
    }

    public static Source source(
            int protocol,
            PacketVector2 raw,
            PacketVector2 analog,
            PacketVector2 motion,
            InputMode mode,
            int deviceOs) {
        if ((protocol <= 0 || BedrockProtocolCapabilities.hasRawMoveVector(protocol))
                && raw != null) return Source.RAW;
        boolean hasAnalog =
                (protocol <= 0 || BedrockProtocolCapabilities.hasAnalogMoveVector(protocol))
                        && analog != null;


        if (motion != null) return Source.MOTION;
        return hasAnalog ? Source.ANALOG : Source.NONE;
    }

    public static Vec3 resolve(
            int protocol,
            PacketVector2 raw,
            PacketVector2 analog,
            PacketVector2 motion,
            InputMode mode,
            int deviceOs,
            boolean inventoryAction) {
        PacketVector2 selected =
                switch (source(protocol, raw, analog, motion, mode, deviceOs)) {
                    case RAW -> raw;
                    case ANALOG -> analog;
                    case MOTION -> motion;
                    case NONE -> null;
                };

        return selected == null
                ? Vec3.ZERO.clone()
                : normalize(selected, motion == null ? selected : motion, inventoryAction);
    }

    public static Vec3 normalize(
            PacketVector2 rawMove, PacketVector2 motion, boolean inventoryAction) {
        if (inventoryAction
                || rawMove == null
                || motion == null
                || !rawMove.finite()
                || !motion.finite()
                || (motion.x() == 0 && motion.y() == 0)) return Vec3.ZERO.clone();
        float x = MathUtil.clamp(rawMove.x(), -1, 1);
        float z = MathUtil.clamp(rawMove.y(), -1, 1);
        Vec3 input = new Vec3(x, 0, z);
        if (MathUtil.sign(input.x) == input.x
                && MathUtil.sign(input.z) == input.z
                && input.x != 0
                && input.z != 0) return input.multiply(0.70710677F);
        float length = input.horizontalLength();
        return length >= 1 ? new Vec3(input.x / length, 0, input.z / length) : input;
    }

    public static Vec3 scale(
            Vec3 raw,
            boolean sprinting,
            boolean swimming,
            boolean inventoryAction,
            boolean sneaking,
            boolean crawling,
            boolean gliding,
            int slowdownTicks,
            float swiftSneakModifier,
            float itemSlowdown) {
        Vec3 input = raw;
        if (sprinting && !swimming && !inventoryAction && input.z <= 0) {
            float forward = 1.0F;
            double length = Math.sqrt((double) input.x * input.x + forward * forward);
            input = new Vec3((float) (input.x / length), input.y, (float) (forward / length));
        }
        input = input.multiply(0.98F);
        if ((sneaking || crawling || gliding) && !swimming) {
            int ticks = slowdownTicks + 1;
            if (ticks > 0) {
                float multiplier = 0.3F + (ticks > 2 ? swiftSneakModifier : 0);
                input = input.multiply(MathUtil.clamp(multiplier, 0, 1));
            }
        }
        return itemSlowdown == 1.0F ? input : input.multiply(itemSlowdown);
    }
}
