package ac.navro.anticheat.collision;

import java.util.Optional;


public record PreparedCollisionStateProfile(boolean mergesStoredDepths, boolean checksOrdinaryBounds) {
    public static Optional<PreparedCollisionStateProfile> forClient(
            int protocol, PreparedCollisionProfile.Abi abi) {
        if (abi == null) return Optional.empty();
        if (protocol == 898) return Optional.of(new PreparedCollisionStateProfile(true, true));
        if ((protocol == 649 || protocol == 662 || protocol == 671 || protocol == 685)
                && abi == PreparedCollisionProfile.Abi.ARMV7)
            return Optional.of(new PreparedCollisionStateProfile(false, false));
        return Optional.empty();
    }
}
