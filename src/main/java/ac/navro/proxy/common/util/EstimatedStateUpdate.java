package ac.navro.proxy.common.util;

import java.util.Objects;
import java.util.function.BooleanSupplier;


public record EstimatedStateUpdate(Runnable update, BooleanSupplier blocking) implements Runnable {
    public EstimatedStateUpdate { Objects.requireNonNull(update); Objects.requireNonNull(blocking); }
    public EstimatedStateUpdate(Runnable update, boolean blocksInput) { this(update, () -> blocksInput); }
    @Override public void run() { update.run(); }
    public boolean blocksInput() { return blocking.getAsBoolean(); }
    public static boolean blocksInput(Runnable task) {
        return !(task instanceof EstimatedStateUpdate update) || update.blocksInput();
    }
}
