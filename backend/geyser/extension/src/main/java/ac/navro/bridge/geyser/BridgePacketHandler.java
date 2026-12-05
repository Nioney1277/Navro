package ac.navro.bridge.geyser;

import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.util.ReferenceCountUtil;
import java.util.function.Consumer;
import org.cloudburstmc.protocol.bedrock.netty.BedrockPacketWrapper;
import org.cloudburstmc.protocol.bedrock.packet.ScriptMessagePacket;

final class BridgePacketHandler extends ChannelInboundHandlerAdapter {
    private final Consumer<String> receive;
    BridgePacketHandler(Consumer<String> receive) { this.receive = receive; }

    @Override
    public void channelRead(ChannelHandlerContext ctx, Object message) throws Exception {
        if (message instanceof BedrockPacketWrapper wrapper && wrapper.getPacket() instanceof ScriptMessagePacket packet) {
            try {
                if (wrapper.getSenderSubClientId() == 0 && wrapper.getTargetSubClientId() == 0
                        && BridgeSession.CHANNEL.equals(packet.getChannel())) receive.accept(packet.getMessage());
            } finally { ReferenceCountUtil.release(message); }
            return;
        }
        ctx.fireChannelRead(message);
    }
}
