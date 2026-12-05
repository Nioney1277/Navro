package ac.navro.anticheat.collision;

import java.util.Optional;


public record PreparedCollisionProfile(AutoStepCandidateMath.Mode arithmetic,
                                       SweptMovement.OverlapResponse overlap) {
    public enum Abi { ARMV7, ARM64 }

    public static Optional<PreparedCollisionProfile> forClient(int protocol, Abi abi) {
        if (abi == null) return Optional.empty();
        if (abi == Abi.ARM64) {
            return switch (protocol) {
                case 686, 844, 860, 898 -> Optional.of(new PreparedCollisionProfile(
                        AutoStepCandidateMath.Mode.FUSED, SweptMovement.OverlapResponse.PRESERVE_OUTWARD));
                default -> Optional.empty();
            };
        }
        return switch (protocol) {
            case 630 -> Optional.of(new PreparedCollisionProfile(null, SweptMovement.OverlapResponse.REPLACE_AXIS));
            case 649, 662, 671 -> Optional.of(new PreparedCollisionProfile(
                    AutoStepCandidateMath.Mode.SEQUENTIAL, SweptMovement.OverlapResponse.REPLACE_AXIS));
            case 685, 712, 729, 748, 766, 776, 786, 800, 818, 819, 827, 859, 898 ->
                    Optional.of(new PreparedCollisionProfile(AutoStepCandidateMath.Mode.SEQUENTIAL,
                            SweptMovement.OverlapResponse.PRESERVE_OUTWARD));
            default -> Optional.empty();
        };
    }
}
