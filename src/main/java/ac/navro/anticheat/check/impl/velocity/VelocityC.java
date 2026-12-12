package ac.navro.anticheat.check.impl.velocity;

import ac.navro.anticheat.ack.LatencyTracker;
import ac.navro.anticheat.check.api.annotations.CheckInfo;
import ac.navro.anticheat.check.api.impl.PingBasedCheck;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.proxy.network.protocol.ClientSynchronization;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.function.LongSupplier;

@CheckInfo(name = "VelocityC")
public final class VelocityC extends PingBasedCheck {
    static final int MIN_SAMPLES = 20;
    static final long IDLE_NS = 30_000_000_000L;
    private final LongSupplier clock;
    private final ArrayDeque<Long> normalDelays = new ArrayDeque<>();
    private LatencyTracker.Latency motionAcknowledgment;
    private long lastNormalSample, lastMotionEnd = Long.MIN_VALUE, generation;
    private int pendingMotions, buffer;

    public record MotionSample(long generation, int count, double mean, double deviation) { }

    public VelocityC(NavroPlayer player) { this(player, System::nanoTime); }

    VelocityC(NavroPlayer player, LongSupplier clock) {
        super(player);
        this.clock = clock;
    }

    public void reset() {
        normalDelays.clear();
        motionAcknowledgment = null;
        lastNormalSample = 0;
        lastMotionEnd = Long.MIN_VALUE;
        pendingMotions = buffer = 0;
        generation++;
    }

    private boolean available() {
        return ClientSynchronization.supportsResponseBarrier(player.protocolVersion())
                && !player.usesEstimatedClientState() && isEnabled()
                && !player.isMovementExempted() && player.isAlive()
                && !player.inLoadingScreen && player.sinceLoadingScreen > 20
                && player.vehicleData == null;
    }

    public MotionSample onMotionSent() {
        if (!available()) { reset(); return null; }
        long now = clock.getAsLong();
        if (lastNormalSample != 0 && now - lastNormalSample > IDLE_NS) {
            normalDelays.clear(); buffer = 0;
        }
        double mean = normalDelays.stream().mapToLong(Long::longValue).average().orElse(0);
        double variance = normalDelays.stream().mapToDouble(value -> (value - mean) * (value - mean))
                .average().orElse(0);
        pendingMotions++;
        return new MotionSample(generation, normalDelays.size(), mean, Math.sqrt(variance));
    }

    public void onMotionAcknowledged(MotionSample sample) {
        if (sample == null || sample.generation() != generation) return;
        pendingMotions = Math.max(0, pendingMotions - 1);
        long now = clock.getAsLong();
        lastMotionEnd = now;
        var acknowledgment = player.getLatencyTracker().currentAcknowledgment();
        if (acknowledgment == null || acknowledgment == motionAcknowledgment) return;
        motionAcknowledgment = acknowledgment;
        if (!available() || !acknowledgment.ours() || sample.count() < MIN_SAMPLES) return;
        long delay = now - acknowledgment.ns();
        if (delay < 0) return;
        double allowance = Math.max(50_000_000.0, sample.deviation() * 3.0);
        if (delay > sample.mean() + allowance) {
            if (++buffer >= 3) {
                fail(String.format(Locale.ROOT, "motion-ack=%.1fms, normal=%.1fms, allowance=%.1fms",
                        delay / 1e6, sample.mean() / 1e6, allowance / 1e6));
                buffer = 2;
            }
        } else buffer = Math.max(0, buffer - 1);
    }

    @Override public void onLatencyAccepted(LatencyTracker.Latency acknowledgment) {
        if (!available()) { reset(); return; }
        if (!acknowledgment.ours() || acknowledgment == motionAcknowledgment || pendingMotions != 0
                || acknowledgment.ns() <= lastMotionEnd) return;
        long now = clock.getAsLong();
        long delay = now - acknowledgment.ns();
        if (delay < 0) return;
        if (lastNormalSample != 0 && now - lastNormalSample > IDLE_NS) {
            normalDelays.clear(); buffer = 0;
        }
        if (normalDelays.size() == 64) normalDelays.removeFirst();
        normalDelays.addLast(delay);
        lastNormalSample = now;
    }
}
