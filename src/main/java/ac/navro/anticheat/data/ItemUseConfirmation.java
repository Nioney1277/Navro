package ac.navro.anticheat.data;


public final class ItemUseConfirmation {
    public record Metadata(boolean using, long sentTick) { }

    private enum ServerUseStart {
        ALLOW_REPEATED_FLAG, AWAITING_PREVIOUS_START, AWAITING_STOP, AWAITING_NEW_START, OBSERVED
    }

    private Metadata pending;
    private ServerUseStart start = ServerUseStart.ALLOW_REPEATED_FLAG;
    private boolean confirmed;

    public void reset() {
        reset(ServerUseStart.ALLOW_REPEATED_FLAG);
    }

    private void reset(ServerUseStart next) {
        pending = null;
        confirmed = false;
        start = next;
    }

    public void continuingConsume() {
        reset(confirmed || pending != null
                ? ServerUseStart.AWAITING_NEW_START : ServerUseStart.AWAITING_PREVIOUS_START);
    }


    public void restartAfterRelease(boolean serverStopped) {
        reset(serverStopped ? ServerUseStart.AWAITING_NEW_START : ServerUseStart.AWAITING_STOP);
    }

    public void sent(Metadata ack, boolean wasUsing, boolean pendingConsume) {
        if (!ack.using()) {
            if (start == ServerUseStart.AWAITING_STOP
                    || pendingConsume && start == ServerUseStart.OBSERVED) {
                reset(ServerUseStart.AWAITING_NEW_START);
            }
            return;
        }
        if (start == ServerUseStart.AWAITING_STOP) return;
        if (start == ServerUseStart.AWAITING_PREVIOUS_START) {
            start = ServerUseStart.AWAITING_NEW_START;
            return;
        }
        if (start == ServerUseStart.OBSERVED) return;
        if (!wasUsing) {
            start = ServerUseStart.OBSERVED;
            pending = ack;
        } else if (start == ServerUseStart.ALLOW_REPEATED_FLAG && !confirmed && pending == null) {
            pending = ack;
        }
    }

    public void acknowledged(Metadata ack) {

        if (pending == ack) {
            pending = null;
            confirmed = true;
        }
    }

    public boolean hasPending() { return pending != null; }
    public boolean isConfirmed() { return confirmed; }
    boolean isAwaitingReleaseStop() { return start == ServerUseStart.AWAITING_STOP; }
}
