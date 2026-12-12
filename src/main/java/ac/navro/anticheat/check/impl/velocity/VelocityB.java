package ac.navro.anticheat.check.impl.velocity;

import ac.navro.anticheat.ack.LatencyTracker;
import ac.navro.anticheat.check.api.Check;
import ac.navro.anticheat.check.api.annotations.CheckInfo;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.PlayerSimulation;
import java.util.ArrayDeque;
import java.util.Locale;
import java.util.function.LongSupplier;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

@CheckInfo(name = "VelocityB")
public final class VelocityB extends Check {
    static final long WINDOW_NS = 50_000_000L;
    static final long IDLE_NS = 30_000_000_000L;
    static final int SAMPLE_SIZE = 20;
    private final PlayerSimulation prediction;
    private final LongSupplier clock;
    private final ArrayDeque<Long> jumps = new ArrayDeque<>();
    private final ArrayDeque<Attempt> pending = new ArrayDeque<>();
    private final ArrayDeque<Boolean> results = new ArrayDeque<>();
    private LatencyTracker.Latency lastAcknowledgment;
    private long lastLocalRevision = -1, lastMotionAt;
    private int successes, evaluated, buffer;

    private static final class Attempt {
        final long at;
        boolean success;
        Attempt(long at, boolean success) { this.at = at; this.success = success; }
    }

    public VelocityB(NavroPlayer player, PlayerSimulation prediction) {
        this(player, prediction, System::nanoTime);
    }

    VelocityB(NavroPlayer player, PlayerSimulation prediction, LongSupplier clock) {
        super(player);
        this.prediction = prediction;
        this.clock = clock;
    }

    public void reset() {
        jumps.clear(); pending.clear(); results.clear();
        successes = evaluated = buffer = 0;
        lastAcknowledgment = null;
        lastLocalRevision = -1;
        lastMotionAt = 0;
    }

    private boolean available() {
        return isEnabled() && !player.isMovementExempted() && player.isAlive()
                && !player.inLoadingScreen && player.sinceLoadingScreen > 20
                && player.vehicleData == null && !prediction.session.teleports().isTeleporting()
                && !prediction.session.teleports().hasPendingBackendRewind()
                && !player.deferClientStateChecks()
                && !prediction.session.fluidState().liquids().water().touching()
                && !prediction.session.fluidState().liquids().lava().touching();
    }

    public void onInput(PlayerAuthInputPacket input) {
        if (!available()) { reset(); return; }
        long now = clock.getAsLong();
        advance(now);
        if (!input.getInputData().contains(PlayerAuthInputData.START_JUMPING) || !player.onGround()) return;
        var iterator = pending.descendingIterator();
        while (iterator.hasNext()) {
            Attempt attempt = iterator.next();
            if (!attempt.success && now >= attempt.at && now - attempt.at <= WINDOW_NS) {
                attempt.success = true;
                return;
            }
        }
        if (jumps.size() == 16) jumps.removeFirst();
        jumps.addLast(now);
    }

    public void onMotionAcknowledged() {
        if (!available()) { reset(); return; }
        long now = clock.getAsLong();
        advance(now);
        var acknowledgment = player.getLatencyTracker().currentAcknowledgment();
        if (acknowledgment != null) {
            if (acknowledgment == lastAcknowledgment) return;
            lastAcknowledgment = acknowledgment;
        } else if (player.usesEstimatedClientState()) {
            long revision = player.localObservationRevision();
            if (revision == lastLocalRevision) return;
            lastLocalRevision = revision;
        } else return;
        if (!player.onGround() && jumps.isEmpty()) return;
        lastMotionAt = now;
        boolean success = !jumps.isEmpty();
        if (success) jumps.removeLast();
        if (pending.size() == 16) pending.removeFirst();
        pending.addLast(new Attempt(now, success));
    }

    private void advance(long now) {
        if (lastMotionAt != 0 && now - lastMotionAt > IDLE_NS) reset();
        while (!jumps.isEmpty() && now - jumps.peekFirst() > WINDOW_NS) jumps.removeFirst();
        while (!pending.isEmpty() && now - pending.peekFirst().at > WINDOW_NS) {
            boolean success = pending.removeFirst().success;
            results.addLast(success);
            if (success) successes++;
            if (results.size() > SAMPLE_SIZE && results.removeFirst()) successes--;
            if (results.size() < SAMPLE_SIZE || ++evaluated % 5 != 1) continue;
            if (successes >= 18) {
                if (++buffer >= 3) {
                    fail(String.format(Locale.ROOT, "jump-reset=%d/%d (%.1f%%), window=50ms",
                            successes, SAMPLE_SIZE, successes * 100.0 / SAMPLE_SIZE));
                    buffer = 2;
                }
            } else buffer = Math.max(0, buffer - 1);
        }
    }
}
