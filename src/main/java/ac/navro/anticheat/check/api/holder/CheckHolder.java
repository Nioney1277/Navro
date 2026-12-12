package ac.navro.anticheat.check.api.holder;
import ac.navro.anticheat.check.api.Check;
import ac.navro.anticheat.check.impl.badpackets.BadPacketA;
import ac.navro.anticheat.check.impl.badpackets.BadPacketB;
import ac.navro.anticheat.check.impl.badpackets.BadPacketC;
import ac.navro.anticheat.check.impl.multiactions.MultiActionsA;
import ac.navro.anticheat.check.impl.multiactions.MultiActionsB;
import ac.navro.anticheat.check.impl.prediction.DebugOffsetA;
import ac.navro.anticheat.check.impl.prediction.Prediction;
import ac.navro.anticheat.check.impl.sprint.SprintA;
import ac.navro.anticheat.check.impl.sprint.SprintB;
import ac.navro.anticheat.check.impl.sprint.SprintC;
import ac.navro.anticheat.check.impl.sprint.SprintD;
import ac.navro.anticheat.check.impl.timer.NegativeTimer;
import ac.navro.anticheat.check.impl.timer.Timer;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.PlayerSimulation;
import java.util.LinkedHashMap;

public final class CheckHolder extends LinkedHashMap<Class<?>, Check> {
    private final NavroPlayer player;
    public CheckHolder(NavroPlayer player) {
        this.player=player;
        put(Timer.class, new Timer(player));
        put(NegativeTimer.class, new NegativeTimer(player));
        put(BadPacketC.class, new BadPacketC(player));
        put(BadPacketA.class, new BadPacketA(player));
        put(BadPacketB.class, new BadPacketB(player));
        put(MultiActionsA.class, new MultiActionsA(player));
        put(MultiActionsB.class, new MultiActionsB(player));
    }

    public void registerPredictionHandlers(PlayerSimulation prediction) {
        put(SprintA.class, new SprintA(player, prediction));
        put(SprintB.class, new SprintB(player, prediction));
        put(SprintC.class, new SprintC(player, prediction));
        put(SprintD.class, new SprintD(player, prediction));
        put(ac.navro.anticheat.check.impl.velocity.VelocityB.class,
                new ac.navro.anticheat.check.impl.velocity.VelocityB(player, prediction));
        put(ac.navro.anticheat.check.impl.velocity.VelocityC.class,
                new ac.navro.anticheat.check.impl.velocity.VelocityC(player));
        put(Prediction.class, new Prediction(player, prediction));
        put(ac.navro.anticheat.check.impl.prediction.VehicleOffset.class,
                new ac.navro.anticheat.check.impl.prediction.VehicleOffset(player,prediction));
        put(DebugOffsetA.class, new DebugOffsetA(player, prediction));
    }

    public boolean enabled(Class<?> type) { return player.checkEnabled(type); }
    public void manuallyFail(Class<?> type, String verbose) {
        Check check = get(type);
        if (check != null) check.fail(verbose);
    }
}
