package ac.navro.anticheat.collision;






public final class AutoStepCandidateMath {
    public enum Mode {

        SEQUENTIAL,

        FUSED
    }

    private AutoStepCandidateMath() { }

    public static float horizontalSquared(float x, float z, Mode mode) {
        java.util.Objects.requireNonNull(mode, "Client arithmetic mode is required");
        float xSquared = x * x;
        return mode == Mode.FUSED ? Math.fma(z, z, xSquared) : z * z + xSquared;
    }


    public static boolean improves(float ordinaryX, float ordinaryZ,
                                   float candidateX, float candidateZ, Mode mode) {
        if (!Float.isFinite(ordinaryX) || !Float.isFinite(ordinaryZ)
                || !Float.isFinite(candidateX) || !Float.isFinite(candidateZ))
            throw new IllegalArgumentException("Native step comparison requires finite movement");
        return horizontalSquared(ordinaryX, ordinaryZ, mode)
                < horizontalSquared(candidateX, candidateZ, mode);
    }
}
