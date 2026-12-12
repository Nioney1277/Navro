package ac.navro.anticheat.ack;

import ac.navro.anticheat.check.api.holder.CheckHolder;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongSupplier;
import java.util.logging.Logger;
import java.util.logging.Level;


public final class LatencyTracker {
    private static final Logger LOG = Logger.getLogger(LatencyTracker.class.getName());
    private static final long INPUT_BURST_GAP_NS = 5_000_000L;
    private static final int REPLY_SAMPLES = 8;
    private static final long REPLY_STAMP_LIMIT_NS = 50_000_000L + INPUT_BURST_GAP_NS;
    private final CheckHolder checks;
    private final LongSupplier milliseconds, nanoseconds;
    private final LinkedHashMap<Long, Latency> pending = new LinkedHashMap<>();
    private boolean detectionEnabled;
    private ac.navro.anticheat.player.NavroPlayer player;
    private java.util.function.LongFunction<ac.navro.anticheat.compensated.cache.entity.EntityCache> entities;

    public void configureVehicleAcknowledgments(ac.navro.anticheat.player.NavroPlayer player,
            java.util.function.LongFunction<ac.navro.anticheat.compensated.cache.entity.EntityCache> entities) {
        this.player = player;
        this.entities = entities;
    }
    private final ThreadLocal<Dispatch> dispatching = new ThreadLocal<>();
    private final ArrayDeque<Long> lookAheadReplies = new ArrayDeque<>();
    private long burstLastNs = Long.MIN_VALUE, previousBurstNs = Long.MIN_VALUE;
    private long latestAnsweredSendNs = Long.MIN_VALUE, answeredAtLastInputNs = Long.MIN_VALUE;
    private long lastInputNs;
    private int aloneBits, replySamples;
    public volatile Latency prevAcceptedLatency;
    public volatile long prevAcceptedTime;
    private volatile long lastClientRoundTripNanos = -1;

    public LatencyTracker(CheckHolder checks) {
        this(checks, System::currentTimeMillis, System::nanoTime);
    }

    public LatencyTracker(CheckHolder checks, LongSupplier milliseconds, LongSupplier nanoseconds) {
        this.checks = checks;
        this.milliseconds = milliseconds;
        this.nanoseconds = nanoseconds;
        this.prevAcceptedTime = milliseconds.getAsLong();
    }

    public Latency currentAcknowledgment() {
        var current = dispatching.get();
        return current == null ? null : current.latency();
    }

    public Long currentAcknowledgmentId() {
        var current = currentAcknowledgment();
        return current == null ? null : current.id();
    }

    public long estimatedHandleNs() {
        var current = dispatching.get();
        return current == null ? nanoseconds.getAsLong() : current.handleNs();
    }

    public long acknowledgmentReplyNs() {
        var current = dispatching.get();
        return current == null ? estimatedHandleNs() : current.replyNs();
    }

    public long estimatedEarlyHandleNs() {
        var current = dispatching.get();
        return current == null ? estimatedHandleNs() : current.earlyNs();
    }

    public long acknowledgmentGroup() {
        var current = currentAcknowledgment();
        return current == null ? -1 : current.id();
    }

    public synchronized long nowLowerBoundNs() { return answeredAtLastInputNs; }
    public long lastClientRoundTripNanos() { return lastClientRoundTripNanos; }
    public synchronized boolean hasInFlight() { return !pending.isEmpty(); }


    public synchronized Deque<Latency> sentQueue() { return new ArrayDeque<>(pending.values()); }

    public synchronized void observeInputArrival(long ns) {
        answeredAtLastInputNs = latestAnsweredSendNs;
        lastInputNs = ns;
        resolveReplies(ns);
        while (!lookAheadReplies.isEmpty()) {
            lookAheadReplies.pollFirst();
            recordReply(false);
        }
        if (burstLastNs != Long.MIN_VALUE && ns - burstLastNs > INPUT_BURST_GAP_NS) {
            previousBurstNs = burstLastNs;
        }
        burstLastNs = ns;
    }

    private void resolveReplies(long ns) {
        while (!lookAheadReplies.isEmpty() && ns - lookAheadReplies.peekFirst() > INPUT_BURST_GAP_NS) {
            lookAheadReplies.pollFirst();
            recordReply(true);
        }
    }

    private void recordReply(boolean alone) {
        aloneBits = (aloneBits << 1 | (alone ? 1 : 0)) & ((1 << REPLY_SAMPLES) - 1);
        replySamples = Math.min(REPLY_SAMPLES, replySamples + 1);
    }

    private boolean repliesAlone() {
        return replySamples >= REPLY_SAMPLES / 2 && Integer.bitCount(aloneBits) * 2 > replySamples;
    }

    public synchronized void queue(long id, boolean ours) { queue(id, ours, null); }

    public synchronized void queue(long id, boolean ours, Runnable task) {
        var tasks = ours ? new ArrayList<Runnable>() : null;
        if (task != null) {
            if (tasks == null) tasks = new ArrayList<>();
            tasks.add(task);
        }
        queue(new Latency(id, milliseconds.getAsLong(), nanoseconds.getAsLong(), ours, tasks));
    }

    public synchronized void queueWithAcks(long id, List<Runnable> tasks) {
        queue(new Latency(id, milliseconds.getAsLong(), nanoseconds.getAsLong(), true, new ArrayList<>(tasks)));
    }

    public synchronized void queue(Latency latency) { pending.put(latency.id(), latency); }


    public void queue(Runnable runnable) {
        synchronized (this) {
            Latency target = pending.isEmpty() ? null : pending.lastEntry().getValue();
            if (target != null) {
                target.addTask(runnable);
                return;
            }
        }
        runnable.run();
    }

    public synchronized boolean hasPending(long id, boolean ours) {
        var match = pending.get(id);
        return match != null && match.ours() == ours;
    }

    public synchronized boolean onResponse(long id) {
        final long replyNs = nanoseconds.getAsLong();
        final Latency match = pending.get(id);
        if (match == null) return false;
        resolveReplies(replyNs);
        if (lookAheadReplies.size() >= REPLY_SAMPLES) lookAheadReplies.pollFirst();
        lookAheadReplies.addLast(replyNs);
        if (match.ours()) lastClientRoundTripNanos = Math.max(0, replyNs - match.ns());

        while (!pending.isEmpty()) {
            var entry = pending.firstEntry();
            Latency head = entry.getValue();
            pending.remove(entry.getKey());
            accept(head, replyNs, lastInputNs);
            prevAcceptedTime = head.ms();
            prevAcceptedLatency = head;
            latestAnsweredSendNs = Math.max(latestAnsweredSendNs, head.ns());
            if (head == match) break;
        }
        return match.ours();
    }


    public synchronized boolean onOrderedResponse() {
        return !pending.isEmpty() && onResponse(pending.firstEntry().getKey());
    }

    private void accept(Latency latency, long replyNs, long inputNs) {
        long handleNs = Math.max(latency.ns(), inputNs);
        long earlyNs;
        if (repliesAlone()) {
            earlyNs = handleNs;
            handleNs = Math.max(handleNs, Math.min(replyNs, inputNs + REPLY_STAMP_LIMIT_NS));
        } else {
            boolean noEarlierChoice = previousBurstNs == Long.MIN_VALUE || burstLastNs != inputNs
                    || previousBurstNs <= latency.ns();
            earlyNs = noEarlierChoice ? handleNs : Math.min(handleNs, previousBurstNs);
        }
        var previous = dispatching.get();
        dispatching.set(new Dispatch(latency, handleNs, replyNs, earlyNs));
        try {
            final var rideAtStart = player == null ? null : player.vehicleData;
            final var candidate = rideAtStart == null ? null : entities.apply(rideAtStart.vehicleRuntimeId);
            final var boatAtStart = candidate != null && candidate.boat() && rideAtStart.driver
                    && candidate.uniqueId() == rideAtStart.vehicleUniqueId ? candidate : null;
            final boolean[] rideCleared = {false};
            latency.run(ack -> {
                final var rideBefore = player == null ? null : player.vehicleData;
                Runnable dispatched = ack;
                if (rideCleared[0] && ack instanceof ac.navro.anticheat.ack.types.EntityInterpolateAck movement
                        && movement.ordinaryActorMove() && movement.boat() == boatAtStart
                        && entities.apply(boatAtStart.runtimeId()) == boatAtStart) {
                    dispatched = movement.withRideClearedInList();
                }
                try { dispatched.run(); }
                finally {
                    if (boatAtStart != null && ack instanceof ac.navro.anticheat.ack.types.VehicleClearAck
                            && rideBefore == rideAtStart && player.vehicleData != rideAtStart) rideCleared[0] = true;
                }
            });
        } finally {
            if (previous == null) dispatching.remove();
            else dispatching.set(previous);
        }
        onLatencyAccepted(latency);
    }

    public void setDetectionEnabled(boolean enabled) { detectionEnabled = enabled; }

    public void onLatencyAccepted(Latency latency) {
        if (!detectionEnabled || checks == null) return;
        for (final var check : checks.values()) {
            if (!checks.enabled(check.getClass())
                    || !(check instanceof ac.navro.anticheat.check.api.impl.PingBasedCheck pingBasedCheck)) continue;
            pingBasedCheck.onLatencyAccepted(latency);
        }
    }

    public synchronized void close() {
        pending.clear();
        lookAheadReplies.clear();
    }

    private record Dispatch(Latency latency, long handleNs, long replyNs, long earlyNs) { }

    public static final class Latency {
        private final long id, ms, ns;
        private final boolean ours;
        private List<Runnable> tasks;
        public Latency(long id, long ms, long ns, boolean ours, List<Runnable> tasks) {
            this.id = id; this.ms = ms; this.ns = ns; this.ours = ours; this.tasks = tasks;
        }
        public long id() { return id; }
        public long ms() { return ms; }
        public long ns() { return ns; }
        public boolean ours() { return ours; }
        public synchronized void addTask(Runnable task) {
            if (tasks == null) tasks = new ArrayList<>();
            tasks.add(task);
        }
        public void run() { run(Runnable::run); }
        private void run(java.util.function.Consumer<Runnable> dispatcher) {
            List<Runnable> snapshot;
            synchronized (this) { snapshot = tasks; tasks = null; }
            if (snapshot == null) return;
            for (Runnable task : snapshot) {
                try { dispatcher.accept(task); }
                catch (Throwable failure) { LOG.log(Level.SEVERE, "Acknowledgment " + id + " handler " + task.getClass().getName() + " threw", failure); }
            }
        }
    }
}
