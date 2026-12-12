package ac.navro.anticheat.prediction.input;

import ac.navro.anticheat.data.input.PacketVector3;
import ac.navro.anticheat.packets.input.legacy.LegacyMovePlayerPackets;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.util.MathUtil;
import ac.navro.anticheat.util.math.Vec3;


final class MovePlayerSendPolicy {
    private static final float POSITION_SQUARED = Float.intBitsToFloat(0x38d1b717);
    private static final float STOP_SQUARED = Float.intBitsToFloat(0x358637be);

    private MovePlayerSendPolicy() {}

    static boolean supports(PlayerSimulation p) {



        return p.livePlayer.isPositionOnlyInput()
                && LegacyMovePlayerPackets.supportsObservations(p.livePlayer.protocolVersion());
    }

    static boolean wouldSend(Vec3 position, Vec3 lastSent, Vec3 velocity) {

        float distance = position.squaredDistanceTo(lastSent);
        return !Float.isFinite(distance)
                || !Float.isFinite(velocity.lengthSquared())
                || distance > POSITION_SQUARED
                || distance > STOP_SQUARED && velocity.lengthSquared() < STOP_SQUARED;
    }

    static boolean wouldSend(
            Vec3 position,
            Vec3 lastSent,
            Vec3 velocity,
            PacketVector3 rotation,
            PacketVector3 lastRotation) {
        return rotationWouldSend(rotation, lastRotation) || wouldSend(position, lastSent, velocity);
    }

    static int quantizedAngle(float degrees) {


        return (byte) (int) (MathUtil.wrapDegrees(degrees) * Float.intBitsToFloat(0x3f360b61));
    }

    static boolean rotationWouldSend(PacketVector3 rotation, PacketVector3 last) {
        if (rotation == null || last == null || !rotation.finite() || !last.finite()) return true;
        int units =
                Math.abs(quantizedAngle(rotation.x()) - quantizedAngle(last.x()))
                        + Math.abs(quantizedAngle(rotation.y()) - quantizedAngle(last.y()))
                        + Math.abs(quantizedAngle(rotation.z()) - quantizedAngle(last.z()));

        return units * 1.40625F > 4F;
    }

    static Vec3 spatialPosition(PlayerSimulation p) {


        return p.livePlayer.movementPacketPosition(p.session.playerYOffset());
    }
}
