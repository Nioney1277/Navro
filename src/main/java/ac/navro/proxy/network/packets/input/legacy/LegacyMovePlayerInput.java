package ac.navro.proxy.network.packets.input.legacy;

import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;


public final class LegacyMovePlayerInput extends PlayerAuthInputPacket {
    public LegacyMovePlayerInput() {
        setDelta(null);
        setMotion(null);
        setAnalogMoveVector(null);
        setRawMoveVector(null);
    }
}
