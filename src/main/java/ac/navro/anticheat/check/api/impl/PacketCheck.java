package ac.navro.anticheat.check.api.impl;

import ac.navro.anticheat.check.api.Check;
import ac.navro.anticheat.player.NavroPlayer;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;

public class PacketCheck extends Check {
    public PacketCheck(NavroPlayer player) { super(player); }
    public boolean onPacketReceive(BedrockPacket packet, boolean cancelled) { return cancelled; }
    public void onPacketSend(BedrockPacket packet) { }
}
