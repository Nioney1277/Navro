package ac.navro.proxy.check.impl.timer;

import ac.navro.proxy.check.api.annotations.CheckInfo;
import ac.navro.proxy.player.PlayerState;
import ac.navro.proxy.common.util.LatencyUtil;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

@CheckInfo(name = "NegativeTimer", setback = 0)
public final class NegativeTimer extends Timer {
    static final long DRIFT_NS = 1_200_000_000L;
    private boolean awaitFirstInputAfterLifecycle;

    public NegativeTimer(final PlayerState player) {
        this(player, System::nanoTime, null);
    }

    NegativeTimer(final PlayerState player, final LongSupplier clock, final Consumer<String> report) {
        super(player, clock, report);
    }

    @Override
    public void onLatencyAccepted(final LatencyUtil.Latency latency) {
        budget.acknowledgeNegative(latency.ns(), clock.getAsLong());
    }

    @Override public void onSynchronizationWait() { resetAfterLifecycle(); }

    public void onDeath() {
        resetAfterLifecycle();
    }

    public void onRespawn() {
        resetAfterLifecycle();
    }

    private void resetAfterLifecycle() {
        awaitFirstInputAfterLifecycle = true;
        budget.resetNegative(clock.getAsLong(), player.tick(), DRIFT_NS);
    }


    public void onAuthInput(final PlayerAuthInputPacket input) {
        final long now = clock.getAsLong();
        if (needsTimerReset() || !player.isAlive()) {
            budget.resetNegative(now, player.tick(), DRIFT_NS);
            awaitFirstInputAfterLifecycle = true;
            return;
        }
        if (awaitFirstInputAfterLifecycle) {
            budget.resetNegative(now, player.tick(), DRIFT_NS);
            awaitFirstInputAfterLifecycle = false;
            return;
        }
        if (player.usesEstimatedClientState()) {


            budget.estimateNegativeActivity(now - player.estimatedClientStateDelayNanos(), now);
        }
        final TimerBudget.NegativeAccounting accounting = budget.accountNegative(
                now, player.tick(), DRIFT_NS, timerGrace());
        if (accounting.flag()) {
            report.accept(formatTimerMillis(accounting.evaluatedBalance()));
            pullBack();
        }
    }
}
