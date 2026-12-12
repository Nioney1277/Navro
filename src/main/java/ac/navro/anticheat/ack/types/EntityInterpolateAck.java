package ac.navro.anticheat.ack.types;

import ac.navro.anticheat.compensated.cache.entity.EntityCache;
import java.util.function.Consumer;


public record EntityInterpolateAck(EntityCache boat, boolean ordinaryActorMove,
        boolean afterRideClearedInList, Consumer<Boolean> handler) implements Runnable {
    public EntityInterpolateAck withRideClearedInList() {
        return new EntityInterpolateAck(boat, ordinaryActorMove, true, handler);
    }
    @Override public void run() { handler.accept(afterRideClearedInList); }
}
