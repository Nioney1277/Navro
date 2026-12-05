package ac.navro.proxy.prediction.collision;

import ac.navro.anticheat.data.input.InputPosition;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;


public final class HistoricalPositionObservation {
    private static final long FIRST_FINITE = 0x00800000L;
    private static final long LAST_FINITE = 0xff7fffffL;
    private HistoricalPositionObservation() { }

    public static boolean matches(HistoricalPositionState.Snapshot frame, Vec3 physical) {
        if (frame == null || !frame.known() || frame.physicalBox() == null
                || frame.nativePosition() == null || physical == null) return false;
        Vec3 feet = frame.physicalBox().feetCenter();
        return physical.x == feet.x && physical.y == feet.y && physical.z == feet.z;
    }

    public static boolean matchesBox(HistoricalPositionState.Snapshot frame, Box box) {
        if (frame == null || !frame.known() || frame.physicalBox() == null || box == null) return false;
        Box saved = frame.physicalBox();
        return saved.minX == box.minX && saved.minY == box.minY && saved.minZ == box.minZ
                && saved.maxX == box.maxX && saved.maxY == box.maxY && saved.maxZ == box.maxZ;
    }


    public static Vec3 residual(InputPosition input, Vec3 physical, HistoricalPositionState.Snapshot frame) {
        if (input == null || !matches(frame, physical)) return null;
        Vec3 expected = frame.nativePosition();
        return new Vec3(input.x() - expected.x, input.y() - expected.y, input.z() - expected.z);
    }






    public static Vec3 physicalTarget(InputPosition input, Vec3 physical,
                                      HistoricalPositionState.Snapshot frame) {
        if (input == null || !matches(frame, physical)) return null;
        Vec3 expected = frame.nativePosition();
        if (input.x() == expected.x && input.y() == expected.y && input.z() == expected.z)
            return physical.clone();
        if (!frame.reconstructedPosition()) return null;
        float height = frame.heightOffset(), usedOffset = frame.lastReconstructionStepOffset();
        if (!Float.isFinite(height) || !Float.isFinite(usedOffset) || !Float.isFinite(input.y())) return null;
        float y = physical.y;
        if (encode(y, height, usedOffset) != input.y()) {
            long first = boundary(input.y(), height, usedOffset, false);
            long last = boundary(input.y(), height, usedOffset, true) - 1;
            if (first > last || first > LAST_FINITE || last < FIRST_FINITE) return null;
            y = value(Math.max(first, Math.min(last, key(y))));
            if (encode(y, height, usedOffset) != input.y()) return null;
        }
        return new Vec3(input.x(), y, input.z());
    }

    private static float encode(float feetY, float height, float usedOffset) {
        return (height + feetY) - usedOffset;
    }
    private static long boundary(float target, float height, float offset, boolean strict) {
        long low = FIRST_FINITE, high = LAST_FINITE + 1;
        while (low < high) {
            long middle = (low + high) >>> 1;
            float encoded = encode(value(middle), height, offset);
            if (encoded < target || strict && encoded == target) low = middle + 1;
            else high = middle;
        }
        return low;
    }
    private static long key(float value) {
        long bits = Integer.toUnsignedLong(Float.floatToRawIntBits(value));
        return (bits & 0x80000000L) != 0 ? (~bits) & 0xffffffffL : bits ^ 0x80000000L;
    }
    private static float value(long key) {
        return Float.intBitsToFloat((int) (key < 0x80000000L ? ~key : key ^ 0x80000000L));
    }
}
