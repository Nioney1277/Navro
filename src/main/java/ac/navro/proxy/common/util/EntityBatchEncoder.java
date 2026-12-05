package ac.navro.proxy.common.util;

import ac.navro.proxy.network.protocol.ClientSynchronization;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.Objects;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicLong;
import org.cloudburstmc.protocol.bedrock.BedrockSession;
import org.cloudburstmc.protocol.bedrock.netty.BedrockBatchWrapper;
import org.cloudburstmc.protocol.bedrock.netty.BedrockPacketWrapper;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.CompressionCodec;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.NetworkStackLatencyPacket;
import org.cloudburstmc.protocol.common.util.VarInts;

public final class EntityBatchEncoder extends ChannelOutboundHandlerAdapter implements AutoCloseable {
    private static final AtomicLong LATENCY_ID_COUNTER = new AtomicLong();
    private final BedrockSession session;
    private final LatencyUtil latency;
    private final Consumer<Runnable> localObservation;
    private final java.util.function.LongSupplier clientRoundTripNanos;
    private final ArrayDeque<LocalCompletion> localCompletions = new ArrayDeque<>();
    private final Map<BedrockPacket, List<Runnable>> staged = new IdentityHashMap<>();
    private final Map<BedrockBatchWrapper, List<Marker>> prepared = new IdentityHashMap<>();
    private final List<Runnable> pending = new ArrayList<>();
    private final Set<Long> ownMarkers = new HashSet<>();
    private boolean closed;
    private boolean flushScheduled;

    private EntityBatchEncoder(BedrockSession session, LatencyUtil latency,
                               Consumer<Runnable> localObservation,
                               java.util.function.LongSupplier clientRoundTripNanos) {
        this.session = session;
        this.latency = latency;
        this.localObservation = Objects.requireNonNull(localObservation);
        this.clientRoundTripNanos = Objects.requireNonNull(clientRoundTripNanos);
    }

    public static EntityBatchEncoder install(BedrockSession session, LatencyUtil latency) {
        return install(session, latency, Runnable::run);
    }


    public static EntityBatchEncoder install(BedrockSession session, LatencyUtil latency,
                                             Consumer<Runnable> localObservation) {
        return install(session, latency, localObservation, () -> {
            Channel channel = session.getPeer().getChannel();


            return channel instanceof org.cloudburstmc.netty.channel.raknet.RakChannel rak
                    ? java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(rak.getPing()) : -1L;
        });
    }

    public static EntityBatchEncoder install(BedrockSession session, LatencyUtil latency,
                                             Consumer<Runnable> localObservation,
                                             java.util.function.LongSupplier clientRoundTripNanos) {
        Channel channel = session.getPeer().getChannel();
        if (!channel.eventLoop().inEventLoop()) throw new IllegalStateException("Install on the session event loop");
        EntityBatchEncoder encoder = new EntityBatchEncoder(session, latency, localObservation, clientRoundTripNanos);
        channel.pipeline().addBefore(CompressionCodec.NAME, "navro-ack-publish", encoder.new Publisher());
        channel.pipeline().addAfter(CompressionCodec.NAME, "navro-ack-batch", encoder);
        return encoder;
    }

    public synchronized void track(BedrockPacket packet, Runnable task) {
        if (closed) throw new IllegalStateException("Batch ACK transport closed");
        staged.computeIfAbsent(packet, ignored -> new ArrayList<>()).add(task);
    }

    public synchronized void discard(BedrockPacket packet) { staged.remove(packet); }

    public synchronized void markPending(Runnable task) {
        if (closed) return;
        pending.add(task);
        if (!flushScheduled) {
            flushScheduled = true;
            session.getPeer().getChannel().eventLoop().execute(() -> {
                synchronized (EntityBatchEncoder.this) {
                    flushScheduled = false;
                    if (closed || pending.isEmpty()) return;
                }
                keepalive();
            });
        }
    }

    public synchronized boolean hasPending() {
        return !staged.isEmpty() || !pending.isEmpty() || !prepared.isEmpty() || !localCompletions.isEmpty();
    }

    public synchronized boolean hasPendingEstimatedState() {
        return staged.values().stream().flatMap(List::stream).anyMatch(EstimatedStateUpdate::blocksInput)
                || pending.stream().anyMatch(EstimatedStateUpdate::blocksInput)
                || localCompletions.stream().flatMap(local -> local.tasks.stream()).anyMatch(EstimatedStateUpdate::blocksInput);
    }

    public void keepalive() {
        synchronized (this) {
            if (closed) return;
            if (!supportsResponseBarrier()) {
                flushLocalObservations();
                return;
            }
            long id = nextLatencyId();
            ownMarkers.add(id);
            NetworkStackLatencyPacket marker = new NetworkStackLatencyPacket();
            marker.setTimestamp(id);
            marker.setFromServer(true);

            session.sendPacket(marker);
        }
    }

    private static long nextLatencyId() {
        return Math.floorMod(LATENCY_ID_COUNTER.getAndIncrement(), 999_999_999L) + 1L;
    }

    @Override public synchronized void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) throws Exception {
        if (closed || !(msg instanceof BedrockBatchWrapper batch)) {
            ctx.write(msg, promise);
            return;
        }
        if (!supportsResponseBarrier()) {
            List<Runnable> tasks = new ArrayList<>();
            for (BedrockPacketWrapper wrapper : batch.getPackets()) {
                List<Runnable> attached = staged.remove(wrapper.getPacket());
                if (attached != null) tasks.addAll(attached);
            }
            tasks.addAll(pending);
            pending.clear();

            writeLocal(ctx, msg, promise, List.copyOf(tasks));
            return;
        }
        List<Marker> wireMarkers = new ArrayList<>();
        List<Runnable> tasks = new ArrayList<>();
        boolean gameData = false;
        for (BedrockPacketWrapper wrapper : batch.getPackets()) {
            BedrockPacket packet = wrapper.getPacket();
            List<Runnable> attached = staged.get(packet);
            if (attached != null) tasks.addAll(attached);
            if (packet instanceof NetworkStackLatencyPacket marker) {
                if (ClientSynchronization.isLatencyBarrier(session.getCodec().getProtocolVersion(), marker.isFromServer())) {
                    long id = marker.getTimestamp();
                    wireMarkers.add(new Marker(id, ownMarkers.contains(id), null));
                }
            } else gameData = true;
        }
        tasks.addAll(pending);
        if (gameData || !tasks.isEmpty()) {
            long id = nextLatencyId();
            NetworkStackLatencyPacket marker = new NetworkStackLatencyPacket();
            marker.setTimestamp(id);
            marker.setFromServer(true);
            ByteBuf frame = ctx.alloc().buffer();
            ByteBuf augmented = null;
            try {
                int packetId = session.getCodec().getPacketDefinition(NetworkStackLatencyPacket.class).getId();
                VarInts.writeUnsignedInt(frame, packetId);
                session.getCodec().tryEncode(session.getPeer().getCodecHelper(), frame, marker);
                ByteBuf raw = batch.getUncompressed();
                augmented = ctx.alloc().buffer(raw.readableBytes() + 5 + frame.readableBytes());
                augmented.writeBytes(raw, raw.readerIndex(), raw.readableBytes());
                VarInts.writeUnsignedInt(augmented, frame.readableBytes());
                augmented.writeBytes(frame, frame.readerIndex(), frame.readableBytes());
                batch.setUncompressed(augmented);
                augmented = null;
                batch.modify();
                List<Runnable> snapshot = List.copyOf(tasks);
                wireMarkers.add(new Marker(id, true, () -> {
                    for (Runnable task : snapshot) {
                        if (closed) return;
                        try { task.run(); } catch (Throwable ignored) { }
                    }
                }));
            } finally {
                frame.release();
                if (augmented != null) augmented.release();
            }
        }
        prepared.put(batch, wireMarkers);
        ChannelPromise completion = promise.unvoid();
        completion.addListener(future -> {
            if (!future.isSuccess()) {
                synchronized (EntityBatchEncoder.this) { prepared.remove(batch); }
            }
        });
        ctx.write(msg, completion);
    }

    private boolean supportsResponseBarrier() {
        return ClientSynchronization.supportsResponseBarrier(session.getCodec().getProtocolVersion());
    }

    private void flushLocalObservations() {
        Channel channel = session.getPeer().getChannel();

        channel.flush();
        if (pending.isEmpty()) return;
        List<Runnable> tasks = List.copyOf(pending);
        pending.clear();
        LocalCompletion local = new LocalCompletion(tasks);
        localCompletions.addLast(local);

        channel.writeAndFlush(Unpooled.EMPTY_BUFFER).addListener(future ->
                completeLocal(local, future.isSuccess()));
    }

    private void writeLocal(ChannelHandlerContext ctx, Object msg, ChannelPromise promise,
                            List<Runnable> tasks) {
        if (tasks.isEmpty()) {
            ctx.write(msg, promise);
            return;
        }
        LocalCompletion local = new LocalCompletion(tasks);
        localCompletions.addLast(local);
        ChannelPromise completion = promise.unvoid();
        completion.addListener(future -> completeLocal(local, future.isSuccess()));
        try {
            ctx.write(msg, completion);
        } catch (RuntimeException | Error failure) {
            completion.tryFailure(failure);
            throw failure;
        }
    }

    public long estimatedStateDelayNanos() {
        return ClientSynchronization.estimatedStateDelayNanos(clientRoundTripNanos.getAsLong());
    }

    private void completeLocal(LocalCompletion local, boolean success) {
        synchronized (this) {
            local.completed = true;
            local.success = success;
            if (closed) return;
            if (success) {
                long delay = estimatedStateDelayNanos();

                local.estimateTimer = session.getPeer().getChannel().eventLoop().schedule(() -> {
                    synchronized (EntityBatchEncoder.this) {
                        if (closed) return;
                        local.estimatedReady = true;
                    }
                    publishLocalEstimates();
                }, delay, java.util.concurrent.TimeUnit.NANOSECONDS);
            }
        }
        publishLocalEstimates();
    }

    private void publishLocalEstimates() {
        List<List<Runnable>> ready = new ArrayList<>();
        synchronized (this) {
            if (closed) return;
            while (!localCompletions.isEmpty()) {
                LocalCompletion next = localCompletions.peekFirst();
                if (!next.completed || next.success && !next.estimatedReady) break;
                localCompletions.removeFirst();
                if (next.success) ready.add(next.tasks);
            }
        }
        for (List<Runnable> tasks : ready) {
            try {
                localObservation.accept(() -> {
                    for (Runnable task : tasks) {
                        synchronized (EntityBatchEncoder.this) { if (closed) return; }
                        try { task.run(); } catch (Throwable ignored) { }
                    }
                });
            } catch (Throwable ignored) { }
        }
    }

    private static final class LocalCompletion {
        private final List<Runnable> tasks;
        private boolean completed, success, estimatedReady;
        private io.netty.util.concurrent.ScheduledFuture<?> estimateTimer;
        private LocalCompletion(List<Runnable> tasks) { this.tasks = tasks; }
    }

    private final class Publisher extends ChannelOutboundHandlerAdapter {
        @Override public void write(ChannelHandlerContext ctx, Object msg, ChannelPromise promise) {
            synchronized (EntityBatchEncoder.this) {
                if (msg instanceof BedrockBatchWrapper batch) {
                    List<Marker> markers = prepared.remove(batch);
                    if (markers != null) {

                        for (BedrockPacketWrapper packet : batch.getPackets()) staged.remove(packet.getPacket());
                        pending.clear();
                        for (Marker marker : markers) {
                            ownMarkers.remove(marker.id());
                            latency.queue(marker.id(), marker.ours(), marker.task());
                        }
                    }
                }
                ctx.write(msg, promise);
            }
        }
    }

    @Override public synchronized void close() {
        closed = true;
        staged.clear();
        prepared.clear();
        pending.clear();
        ownMarkers.clear();
        for (LocalCompletion local : localCompletions) {
            if (local.estimateTimer != null) local.estimateTimer.cancel(false);
        }
        localCompletions.clear();
        latency.close();
    }

    private record Marker(long id, boolean ours, Runnable task) { }
}
