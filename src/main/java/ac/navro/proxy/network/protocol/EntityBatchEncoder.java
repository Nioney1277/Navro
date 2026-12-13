package ac.navro.proxy.network.protocol;
import ac.navro.anticheat.ack.EstimatedStateUpdate;
import ac.navro.anticheat.ack.LatencyTracker;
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
import java.util.Objects;
import java.util.Set;
import java.util.function.Consumer;
import org.cloudburstmc.protocol.bedrock.BedrockSession;
import org.cloudburstmc.protocol.bedrock.netty.BedrockBatchWrapper;
import org.cloudburstmc.protocol.bedrock.netty.BedrockPacketWrapper;
import org.cloudburstmc.protocol.bedrock.netty.codec.compression.CompressionCodec;
import org.cloudburstmc.protocol.bedrock.packet.BedrockPacket;
import org.cloudburstmc.protocol.bedrock.packet.NetworkStackLatencyPacket;
import org.cloudburstmc.protocol.common.util.VarInts;

public final class EntityBatchEncoder extends ChannelOutboundHandlerAdapter implements AutoCloseable {
    private final BedrockSession session;
    private final LatencyTracker latency;
    private final Consumer<Runnable> localObservation;
    private final java.util.function.LongSupplier clientRoundTripNanos;
    private final ArrayDeque<LocalCompletion> localCompletions = new ArrayDeque<>();
    private final Map<BedrockPacket, List<Runnable>> staged = new IdentityHashMap<>();
    private final Map<BedrockBatchWrapper, Prepared> prepared = new IdentityHashMap<>();
    private final ac.navro.anticheat.ack.BatchAcknowledgmentTransport acknowledgments =
            new ac.navro.anticheat.ack.BatchAcknowledgmentTransport();
    private final Set<Long> ownMarkers = new HashSet<>();
    private boolean closed;
    private long acknowledgmentOrder;
    private record OrderedAcknowledgment(long order, Runnable task) implements Runnable {
        @Override public void run() { task.run(); }
    }
    private Runnable ordered(Runnable task) {
        return supportsResponseBarrier() ? new OrderedAcknowledgment(acknowledgmentOrder++, task) : task;
    }
    private static List<Runnable> orderedSnapshot(List<Runnable> tasks) {
        return tasks.stream().map(OrderedAcknowledgment.class::cast)
                .sorted(java.util.Comparator.comparingLong(OrderedAcknowledgment::order))
                .map(OrderedAcknowledgment::task).toList();
    }
    private java.util.function.LongSupplier latencyMagnitude = () -> ac.navro.anticheat.packets.other.NetworkLatencyPackets.LATENCY_MAGNITUDE;

    public void configureLatencyMagnitude(java.util.function.LongSupplier magnitude) {
        latencyMagnitude = Objects.requireNonNull(magnitude);
    }

    private EntityBatchEncoder(BedrockSession session, LatencyTracker latency,
                               Consumer<Runnable> localObservation,
                               java.util.function.LongSupplier clientRoundTripNanos) {
        this.session = session;
        this.latency = latency;
        this.localObservation = Objects.requireNonNull(localObservation);
        this.clientRoundTripNanos = Objects.requireNonNull(clientRoundTripNanos);
    }

    public static EntityBatchEncoder install(BedrockSession session, LatencyTracker latency) {
        return install(session, latency, Runnable::run);
    }


    public static EntityBatchEncoder install(BedrockSession session, LatencyTracker latency,
                                             Consumer<Runnable> localObservation) {
        return install(session, latency, localObservation, () -> {
            Channel channel = session.getPeer().getChannel();


            return channel instanceof org.cloudburstmc.netty.channel.raknet.RakChannel rak
                    ? java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(rak.getPing()) : -1L;
        });
    }

    public static EntityBatchEncoder install(BedrockSession session, LatencyTracker latency,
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
        staged.computeIfAbsent(packet, ignored -> new ArrayList<>()).add(ordered(task));
    }

    public synchronized void discard(BedrockPacket packet) { staged.remove(packet); }

    public synchronized void markPending(Runnable task) {
        if (closed) return;
        acknowledgments.markPending(ordered(task));
        if (!supportsResponseBarrier()) session.getPeer().getChannel().eventLoop().execute(() -> {
            synchronized (EntityBatchEncoder.this) { if (!closed) flushLocalObservations(); }
        });

    }

    public synchronized boolean hasPending() {
        return !staged.isEmpty() || acknowledgments.hasPending() || !prepared.isEmpty() || !localCompletions.isEmpty();
    }

    public synchronized boolean hasPendingEstimatedState() {
        return staged.values().stream().flatMap(List::stream).anyMatch(EstimatedStateUpdate::blocksInput)
                || acknowledgments.snapshotPending().stream().anyMatch(EstimatedStateUpdate::blocksInput)
                || localCompletions.stream().flatMap(local -> local.tasks.stream()).anyMatch(EstimatedStateUpdate::blocksInput);
    }

    public void keepalive() {
        synchronized (this) {
            if (closed) return;
            if (!supportsResponseBarrier()) {
                flushLocalObservations();
                return;
            }

            session.getPeer().getChannel().flush();
            long id = nextLatencyId();
            long wireId = ac.navro.anticheat.packets.other.NetworkLatencyPackets.wireTimestamp(
                    session.getCodec().getProtocolVersion(), id, latencyMagnitude.getAsLong());
            ownMarkers.add(wireId);
            NetworkStackLatencyPacket marker = new NetworkStackLatencyPacket();
            marker.setTimestamp(wireId);
            marker.setFromServer(true);
            session.sendPacketImmediately(marker);
        }
    }

    private static long nextLatencyId() {
        return ac.navro.anticheat.ack.BatchAcknowledgmentTransport.nextId();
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
            tasks.addAll(acknowledgments.drainPending());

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
                    wireMarkers.add(new Marker(id, ownMarkers.contains(id), List.of()));
                }
            } else gameData = true;
        }
        List<Runnable> unbound = acknowledgments.drainPending();
        tasks.addAll(unbound);
        if (gameData || !tasks.isEmpty()) {
            long id = nextLatencyId();
            NetworkStackLatencyPacket marker = new NetworkStackLatencyPacket();
            marker.setTimestamp(ac.navro.anticheat.packets.other.NetworkLatencyPackets.wireTimestamp(
                    session.getCodec().getProtocolVersion(), id, latencyMagnitude.getAsLong()));
            marker.setFromServer(true);
            ByteBuf frame = ctx.alloc().buffer();
            try {
                int packetId = session.getCodec().getPacketDefinition(NetworkStackLatencyPacket.class).getId();
                VarInts.writeUnsignedInt(frame, packetId);
                session.getCodec().tryEncode(session.getPeer().getCodecHelper(), frame, marker);
                appendClosingFrame(ctx, batch, frame);
                List<Runnable> snapshot = orderedSnapshot(tasks);
                wireMarkers.add(new Marker(marker.getTimestamp(), true, snapshot));
            } finally {
                frame.release();
            }
        }
        prepared.put(batch, new Prepared(wireMarkers, unbound));
        ChannelPromise completion = promise.unvoid();
        completion.addListener(future -> {
            if (!future.isSuccess()) {
                synchronized (EntityBatchEncoder.this) {
                    var failed = prepared.remove(batch);
                    if (failed != null) acknowledgments.restorePending(failed.unbound());
                }
            }
        });
        ctx.write(msg, completion);
    }

    private static void appendClosingFrame(ChannelHandlerContext ctx, BedrockBatchWrapper batch, ByteBuf frame) {
        ByteBuf raw = batch.getUncompressed();
        if (raw != null && batch.refCnt() == 1 && raw.refCnt() == 1 && !raw.isReadOnly()) {
            int writerIndex = raw.writerIndex();
            try {
                raw.ensureWritable(5 + frame.readableBytes());
                VarInts.writeUnsignedInt(raw, frame.readableBytes());
                raw.writeBytes(frame, frame.readerIndex(), frame.readableBytes());
            } catch (RuntimeException | Error failure) {
                raw.writerIndex(writerIndex);
                throw failure;
            }
        } else {
            int readable = raw == null ? 0 : raw.readableBytes();
            ByteBuf augmented = ctx.alloc().buffer(readable + 5 + frame.readableBytes());
            boolean installed = false;
            try {
                if (raw != null) augmented.writeBytes(raw, raw.readerIndex(), readable);
                VarInts.writeUnsignedInt(augmented, frame.readableBytes());
                augmented.writeBytes(frame, frame.readerIndex(), frame.readableBytes());
                batch.setUncompressed(augmented);
                installed = true;
            } finally {
                if (!installed) augmented.release();
            }
        }
        batch.modify();
    }

    @Override public synchronized void flush(ChannelHandlerContext ctx) throws Exception {


        if (!closed && supportsResponseBarrier() && acknowledgments.hasPending()) {
            var batch = BedrockBatchWrapper.newInstance();
            batch.setUncompressed(ctx.alloc().buffer(0));
            write(ctx, batch, ctx.newPromise());
        }
        ctx.flush();
    }

    private boolean supportsResponseBarrier() {
        return ClientSynchronization.supportsResponseBarrier(session.getCodec().getProtocolVersion());
    }

    private void flushLocalObservations() {
        Channel channel = session.getPeer().getChannel();

        channel.flush();
        if (!acknowledgments.hasPending()) return;
        List<Runnable> tasks = acknowledgments.drainPending();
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
                    Prepared publication = prepared.remove(batch);
                    if (publication != null) {

                        for (BedrockPacketWrapper packet : batch.getPackets()) staged.remove(packet.getPacket());

                        for (Marker marker : publication.markers()) {
                            ownMarkers.remove(marker.id());
                            long id = ac.navro.anticheat.packets.other.NetworkLatencyPackets.sentId(
                                    session.getCodec().getProtocolVersion(), marker.id(), latencyMagnitude.getAsLong());
                            if (marker.ours()) latency.queueWithAcks(id, marker.tasks());
                            else latency.queue(id, false);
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
        acknowledgments.drainPending();
        ownMarkers.clear();
        for (LocalCompletion local : localCompletions) {
            if (local.estimateTimer != null) local.estimateTimer.cancel(false);
        }
        localCompletions.clear();
        latency.close();
    }

    private record Marker(long id, boolean ours, List<Runnable> tasks) { }
    private record Prepared(List<Marker> markers, List<Runnable> unbound) { }
}
