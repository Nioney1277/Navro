package ac.navro.anticheat.collision;

import ac.navro.anticheat.util.math.Vec3;
import java.util.Optional;


public final class MoveRequestPreparation {
    private MoveRequestPreparation() { }


    public record TravelAddition(Vec3 travelPosition, Vec3 movement,
                                 float contributionX, float contributionZ) { }


    public record TravelAssignment(Vec3 travelPosition, Vec3 travelVelocity, Vec3 movement) { }





    public static Optional<TravelAssignment> assignTravel(int protocol, PreparedCollisionProfile.Abi abi,
            Vec3 position, Vec3 velocity) {
        if (!assignmentSupported(protocol, abi) || !finite(position) || !finite(velocity))
            return Optional.empty();
        return Optional.of(new TravelAssignment(position.clone(), velocity.clone(), velocity.clone()));
    }


    public record BlockSlowdown(Vec3 movement, Vec3 velocity, Vec3 multiplier, boolean applied) { }






    public static Optional<TravelAddition> addTravel(int protocol, PreparedCollisionProfile.Abi abi,
            Vec3 position, Vec3 velocity, Vec3 existingMovement) {
        if (!travelSupported(protocol, abi) || !finite(position) || !finite(velocity)
                || !finite(existingMovement)) return Optional.empty();
        return Optional.of(new TravelAddition(position.clone(),
                new Vec3(existingMovement.x + velocity.x, existingMovement.y + velocity.y,
                        existingMovement.z + velocity.z), velocity.x, velocity.z));
    }






    public static Optional<BlockSlowdown> applyBlockSlowdown(int protocol, PreparedCollisionProfile.Abi abi,
            Vec3 movement, Vec3 velocity, Vec3 multiplier) {
        if (!(supported(protocol, abi) || protocol == 630 && abi == PreparedCollisionProfile.Abi.ARMV7)
                || !finite(movement) || !finite(velocity)
                || !finite(multiplier)) return Optional.empty();
        boolean active = multiplier.x != 0F || multiplier.y != 0F || multiplier.z != 0F;
        return Optional.of(active
                ? new BlockSlowdown(new Vec3(movement.x * multiplier.x, movement.y * multiplier.y,
                        movement.z * multiplier.z), new Vec3(0F, 0F, 0F), new Vec3(0F, 0F, 0F), true)
                : new BlockSlowdown(movement.clone(), velocity.clone(), multiplier.clone(), false));
    }






    public static Optional<Vec3> cap(int protocol, PreparedCollisionProfile.Abi abi,
            Vec3 movement, boolean suppressMovement) {
        if (!capSupported(protocol, abi) || !finite(movement)) return Optional.empty();
        return Optional.of(Math.abs(movement.x) > 500F || Math.abs(movement.y) > 500F
                || Math.abs(movement.z) > 500F || suppressMovement
                ? new Vec3(0F, 0F, 0F) : movement.clone());
    }

    private static boolean travelSupported(int protocol, PreparedCollisionProfile.Abi abi) {
        return supported(protocol, abi);
    }

    private static boolean assignmentSupported(int protocol, PreparedCollisionProfile.Abi abi) {
        return abi == PreparedCollisionProfile.Abi.ARMV7
                && (protocol == 630 || protocol == 649 || protocol == 662 || protocol == 671);
    }

    private static boolean capSupported(int protocol, PreparedCollisionProfile.Abi abi) {
        return supported(protocol, abi) || assignmentSupported(protocol, abi)
                || abi == PreparedCollisionProfile.Abi.ARMV7
                && (protocol == 594 || protocol == 618 || protocol == 622);
    }

    private static boolean supported(int protocol, PreparedCollisionProfile.Abi abi) {
        return protocol == 898 && abi != null;
    }

    private static boolean finite(Vec3 value) {
        return value != null && Float.isFinite(value.x) && Float.isFinite(value.y) && Float.isFinite(value.z);
    }
}
