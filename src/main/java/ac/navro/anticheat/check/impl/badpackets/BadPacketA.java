package ac.navro.anticheat.check.impl.badpackets;
import ac.navro.anticheat.check.api.annotations.CheckInfo;
import ac.navro.anticheat.check.api.impl.PacketCheck;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.util.MathUtil;
import org.cloudburstmc.math.vector.Vector2f;
import org.cloudburstmc.math.vector.Vector3f;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

@CheckInfo(name = "Bad Packet", type = "A")
public class BadPacketA extends PacketCheck {
    public BadPacketA(NavroPlayer player) { super(player); }

    @Override public boolean onPacketReceive(BedrockPacket input, boolean cancelled) {
        if (input instanceof PlayerAuthInputPacket packet) {
            Vector3f pos = packet.getPosition();
            Vector3f delta = packet.getDelta();
            boolean legacy = packet instanceof ac.navro.anticheat.packets.input.legacy.LegacyMovePlayerInput;
            if (pos == null || packet.getRotation() == null || !MathUtil.isValid(pos)
                    || !MathUtil.isValid(packet.getRotation())
                    || (delta == null ? !legacy : !MathUtil.isValid(delta))) {
                fail("pos=" + pos + ", rot=" + packet.getRotation() + ", delta=" + delta);
                return true;
            }
            if (invalid(packet.getMotion()) || invalid(packet.getRawMoveVector()) || invalid(packet.getAnalogMoveVector())) {
                fail("non-finite movement input vector");
                return true;
            }
        }
        return cancelled;
    }

    private static boolean invalid(Vector2f vector) {
        return vector != null && !MathUtil.isValid(vector);
    }
}
