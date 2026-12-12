package ac.navro.proxy.network;
import ac.navro.proxy.network.protocol.SupportedCodecs;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import io.netty.util.ReferenceCountUtil;
import java.util.concurrent.ScheduledFuture;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import org.cloudburstmc.netty.channel.raknet.config.RakChannelOption;
import org.cloudburstmc.netty.channel.raknet.packet.RakMessage;

public final class ConnectionRoutingHandler extends ChannelInboundHandlerAdapter {
    private static final io.netty.util.AttributeKey<InitialBedrockHandshake.Declaration> DECLARATION =
            io.netty.util.AttributeKey.valueOf("navro.initialProtocolDeclaration");

    public static int declaredProtocol(Channel channel) {
        var declaration = channel.attr(DECLARATION).get();
        return declaration == null ? 0 : declaration.protocol();
    }
    private final int raknetVersion;
    private final ac.navro.proxy.network.protocol.BackendType backendType;
    private final Consumer<Channel> detection;
    private final BiConsumer<Channel, InitialBedrockHandshake.Declaration> forwarding;
    private ScheduledFuture<?> timeout;

    public ConnectionRoutingHandler(int raknetVersion, Consumer<Channel> detection,
                             BiConsumer<Channel, InitialBedrockHandshake.Declaration> forwarding) {
        this(raknetVersion, ac.navro.proxy.network.protocol.BackendType.NAVRO, detection, forwarding);
    }
    public ConnectionRoutingHandler(int raknetVersion, ac.navro.proxy.network.protocol.BackendType backendType,
                             Consumer<Channel> detection,
                             BiConsumer<Channel, InitialBedrockHandshake.Declaration> forwarding) {
        this.raknetVersion = raknetVersion;
        this.backendType = java.util.Objects.requireNonNull(backendType);
        this.detection = detection;
        this.forwarding = forwarding;
    }

    @Override public void handlerAdded(ChannelHandlerContext ctx) {
        timeout = ctx.executor().schedule(() -> ctx.close(), 10, TimeUnit.SECONDS);
    }

    @Override public void channelRead(ChannelHandlerContext ctx, Object message) {
        if (!(message instanceof RakMessage frame)) {
            ReferenceCountUtil.release(message);
            ctx.close();
            return;
        }
        try {
            var declaration = InitialBedrockHandshake.inspect(frame.content(), raknetVersion);
            ctx.channel().attr(DECLARATION).set(declaration);


            ctx.channel().config().setOption(RakChannelOption.RAK_PROTOCOL_VERSION, declaration.raknetVersion());
            if (SupportedCodecs.forBackend(declaration.protocol(), backendType) != null) detection.accept(ctx.channel());
            else forwarding.accept(ctx.channel(), declaration);
        } catch (Exception error) {
            ReferenceCountUtil.release(message);
            System.out.println("[NavroProxy] Connection rejected: " + error.getMessage());
            ctx.close();
            return;
        }
        ctx.pipeline().remove(this);
        ctx.fireChannelRead(message);
    }

    @Override public void handlerRemoved(ChannelHandlerContext ctx) {
        if (timeout != null) timeout.cancel(false);
    }

    @Override public void channelInactive(ChannelHandlerContext ctx) {
        if (timeout != null) timeout.cancel(false);
        ctx.fireChannelInactive();
    }

    @Override public void exceptionCaught(ChannelHandlerContext ctx, Throwable error) { ctx.close(); }
}
