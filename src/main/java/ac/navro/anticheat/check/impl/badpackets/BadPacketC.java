package ac.navro.anticheat.check.impl.badpackets;

import ac.navro.anticheat.check.api.annotations.CheckInfo;
import ac.navro.anticheat.check.api.impl.PacketCheck;
import ac.navro.anticheat.player.NavroPlayer;

import org.cloudburstmc.protocol.bedrock.data.PlayerActionType;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.PlayerActionPacket;
import org.cloudburstmc.protocol.bedrock.packet.RespawnPacket;

@CheckInfo(name = "Bad Packet", type = "C")
public final class BadPacketC extends PacketCheck {
    public BadPacketC(NavroPlayer player) {
        super(player);
    }

    @Override
    public boolean onPacketReceive(BedrockPacket input, boolean cancelled) {
        if (cancelled || player.acknowledgedDead) return cancelled;

        if (input instanceof RespawnPacket
                || (input instanceof PlayerActionPacket action
                        && action.getAction() == PlayerActionType.RESPAWN)) {
            fail();
        }

        return cancelled;
    }
}
