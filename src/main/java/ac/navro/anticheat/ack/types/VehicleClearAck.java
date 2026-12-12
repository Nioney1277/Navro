package ac.navro.anticheat.ack.types;


public record VehicleClearAck(Runnable handler) implements Runnable {
    @Override public void run() { handler.run(); }
}
