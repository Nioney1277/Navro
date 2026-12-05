package ac.navro.anticheat.collision;

import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;
import java.util.List;
import java.util.function.Predicate;

public final class LegacySneakEdgePhysics {
    private LegacySneakEdgePhysics() { }

    public static SneakEdgePhysics.Result resolve(Box box, List<Box> collisions,
                                                  Vec3 submitted, float maxAutoStep) {
        return resolve(box, query -> collisions.stream().anyMatch(query::intersects), submitted, maxAutoStep);
    }

    public static SneakEdgePhysics.Result resolve(Box box, Predicate<Box> hasSupport,
                                                  Vec3 submitted, float maxAutoStep) {
        float x = submitted.x;
        float z = submitted.z;
        float distance = -(maxAutoStep * 1.01F);
        Box inset = Box.fromNativeBounds(box.minX + 0.025F, box.minY, box.minZ + 0.025F,
                box.maxX - 0.025F, box.maxY, box.maxZ - 0.025F);
        while (x != 0.0F && !hasSupport.test(inset.offset(x, distance, 0.0F))) x = approachZero(x);
        while (z != 0.0F && !hasSupport.test(inset.offset(0.0F, distance, z))) z = approachZero(z);
        while (x != 0.0F && z != 0.0F && !hasSupport.test(inset.offset(x, distance, z))) {
            x = approachZero(x);
            z = approachZero(z);
        }
        return new SneakEdgePhysics.Result(new Vec3(x, submitted.y, z), false, false);
    }

    private static float approachZero(float value) {
        if (value < 0.05F && value >= -0.05F) return 0.0F;
        return value + (value > 0.0F ? -0.05F : 0.05F);
    }
}
