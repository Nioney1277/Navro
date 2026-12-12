package ac.navro.anticheat.ack;

import java.util.List;
import java.util.concurrent.atomic.AtomicLong;


public final class BatchAcknowledgmentTransport {
    private static final AtomicLong ID_COUNTER = new AtomicLong();
    private final PendingAckBucket bucket = new PendingAckBucket();

    public static long nextId() { return Math.floorMod(ID_COUNTER.getAndIncrement(), 1_000_000_000L); }
    public void markPending(Runnable ack) { bucket.add(ack); }
    public List<Runnable> drainPending() { return bucket.drain(); }
    public List<Runnable> snapshotPending() { return bucket.snapshot(); }
    public void restorePending(List<Runnable> snapshot) { bucket.restoreFirst(snapshot); }
    public boolean hasPending() { return !bucket.isEmpty(); }
}
