package ac.navro.proxy.network.protocol;


public final class ClientSynchronization {

    public static final long ESTIMATED_STATE_TOLERANCE_NANOS = java.util.concurrent.TimeUnit.MILLISECONDS.toNanos(250);

    private ClientSynchronization() { }


    public static long estimatedStateDelayNanos(long clientRoundTripNanos) {
        long rtt = Math.max(0, clientRoundTripNanos);
        return rtt / 2 + rtt % 2 + ESTIMATED_STATE_TOLERANCE_NANOS;
    }


    public static boolean isLatencyBarrier(int protocol, boolean serverProbe) {
        return serverProbe || !(protocol == 332 || protocol == 340 || protocol == 354 || protocol == 361);
    }

    public static boolean supportsResponseBarrier(int protocol) {


        return protocol != 282 && protocol != 291 && protocol != 313;
    }
}
