package ac.navro.anticheat.collision;

import ac.navro.anticheat.util.math.Vec3;
import java.util.Optional;
import java.util.OptionalLong;


public final class VariableAutoStep {
    private VariableAutoStep() { }

    public record Heights(float base, float riding, float specialTerrain) { }
    public enum Source { BASE, RIDING, SPECIAL_TERRAIN, SERVER_DISABLED }
    public record Selection(float height, Source source) { }


    @FunctionalInterface
    public interface BlockProperties {
        OptionalLong at(int x, int y, int z);
    }

    public static final long SPECIAL_TERRAIN = 1L << 43;
    public static final long PROBE_BELOW = 1L << 8;
    private static final Heights SERVER_FALLBACK = new Heights(.5625F, 1.0625F, .5625F);








    public static Optional<Selection> selectEntity(int protocol, PreparedCollisionProfile.Abi abi,
            Heights heights, Vec3 position, float physicalMinY, boolean onGroundPresent,
            int vehicleSeatCount, byte seatIndex, boolean actorFlag44, BlockProperties blocks) {
        if (!supported(protocol, abi) || !finite(heights) || position == null
                || !coordinate(position.x) || !coordinate(position.z)
                || onGroundPresent && (!coordinate(physicalMinY) || blocks == null))
            return Optional.empty();
        if (onGroundPresent) {
            int x = floor(position.x), y = floor(physicalMinY), z = floor(position.z);
            var current = blocks.at(x, y, z);
            if (current.isEmpty()) return Optional.empty();
            long properties = current.getAsLong();
            if ((properties & SPECIAL_TERRAIN) != 0)
                return Optional.of(new Selection(heights.specialTerrain, Source.SPECIAL_TERRAIN));
            if ((properties & PROBE_BELOW) != 0 || physicalMinY <= (float) y) {
                var below = blocks.at(x, y - 1, z);
                if (below.isEmpty()) return Optional.empty();
                if ((below.getAsLong() & SPECIAL_TERRAIN) != 0)
                    return Optional.of(new Selection(heights.specialTerrain, Source.SPECIAL_TERRAIN));
            }
        }
        boolean validSeat = vehicleSeatCount >= 0 && seatIndex >= 0 && seatIndex < vehicleSeatCount;
        return Optional.of(validSeat && actorFlag44
                ? new Selection(heights.riding, Source.RIDING)
                : new Selection(heights.base, Source.BASE));
    }


    public static Optional<Selection> selectServer(int protocol, PreparedCollisionProfile.Abi abi,
            Heights configured, boolean controlledByLocalInstance, boolean enabledWithoutLocalControl,
            Vec3 position, float physicalMinY, boolean onGroundPresent, int vehicleSeatCount,
            byte seatIndex, boolean actorFlag44, BlockProperties blocks) {
        if (!supported(protocol, abi)) return Optional.empty();
        if (!controlledByLocalInstance && !enabledWithoutLocalControl)
            return Optional.of(new Selection(0F, Source.SERVER_DISABLED));
        return selectEntity(protocol, abi, controlledByLocalInstance ? configured : SERVER_FALLBACK,
                position, physicalMinY, onGroundPresent, vehicleSeatCount, seatIndex, actorFlag44, blocks);
    }

    private static boolean supported(int protocol, PreparedCollisionProfile.Abi abi) {
        return protocol == 898 && abi != null;
    }

    private static boolean finite(Heights value) {
        return value != null && Float.isFinite(value.base) && Float.isFinite(value.riding)
                && Float.isFinite(value.specialTerrain);
    }


    private static boolean coordinate(float value) {
        return Float.isFinite(value) && value >= -2147483648F && value < 2147483648F;
    }

    private static int floor(float value) { return (int) Math.floor((double) value); }
}
