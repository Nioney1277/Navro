package ac.navro.proxy.common.util;

import ac.navro.proxy.network.protocol.ClientSynchronization;
import java.util.ArrayDeque;
import java.util.Objects;
import java.util.function.LongSupplier;


public final class EstimatedStateQueue implements AutoCloseable {
    private final LongSupplier clock;
    private final ArrayDeque<Entry> pending = new ArrayDeque<>();
    private boolean closed;

    public EstimatedStateQueue() { this(System::nanoTime); }
    public EstimatedStateQueue(LongSupplier clock) { this.clock = Objects.requireNonNull(clock); }

    public void enqueue(long clientRoundTripNanos, Runnable update) {
        enqueue(clientRoundTripNanos, update, true);
    }
    public void enqueue(long clientRoundTripNanos, Runnable update, boolean blocksInput) {
        enqueue(clientRoundTripNanos, update, () -> blocksInput);
    }
    public void enqueue(long clientRoundTripNanos, Runnable update, java.util.function.BooleanSupplier blocksInput) {
        if (closed) return;
        pending.addLast(new Entry(clock.getAsLong()
                + ClientSynchronization.estimatedStateDelayNanos(clientRoundTripNanos), Objects.requireNonNull(update), Objects.requireNonNull(blocksInput)));
    }

    public void drain() {
        while (!closed && !pending.isEmpty() && clock.getAsLong() - pending.peekFirst().readyAt() >= 0) {
            Runnable update = pending.removeFirst().update();
            update.run();
        }
    }

    public boolean hasPending() { return !pending.isEmpty(); }
    public boolean hasPendingEstimatedState() { return pending.stream().anyMatch(entry -> entry.blocksInput().getAsBoolean()); }

    @Override public void close() { closed = true; pending.clear(); }
    private record Entry(long readyAt, Runnable update, java.util.function.BooleanSupplier blocksInput) { }
}
