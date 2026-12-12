package ac.navro.anticheat.prediction.vehicle;
import ac.navro.anticheat.compensated.cache.entity.EntityCache;
import ac.navro.anticheat.data.FluidState;
import ac.navro.anticheat.player.PlayerSession;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;

public final class BoatDismountPhysics {
    private BoatDismountPhysics() { }

    public static java.util.List<Vec3> horizontalOffsets(Vec3 current, Vec3 previous) {
        float dx = current.x - previous.x, dz = current.z - previous.z;
        float squared = (dx * dx + 0.0F) + dz * dz;
        Vec3 forward;
        if (squared > Float.intBitsToFloat(0x38cd8ab8)) {
            if (Math.abs(dx) > Math.abs(dz)) dz = 0;
            else dx = 0;
            float inverse = 1.0F / (float) StrictMath.sqrt((dx * dx + 0.0F) + dz * dz);
            forward = new Vec3(dx * inverse, 0, dz * inverse);
        } else forward = new Vec3(-1, 0, 0);
        Vec3 side = new Vec3(-forward.z, 0, forward.x);
        Vec3 reverse = side.multiply(-1), backward = forward.multiply(-1);
        return java.util.List.of(side, reverse, side.subtract(forward), reverse.subtract(forward),
                side.add(forward), reverse.add(forward), backward, forward);
    }

    public static Vec3 supportedExit(PlayerSession session, EntityCache actor) {
        var player = session.player();
        if ((player.protocolVersion() != 2225 && player.protocolVersion() != 2259) || !actor.boat() || actor.getCurrent() == null || !player.onGround()
                || actor.dimension() != session.world().dimension()
                || actor.getDimensions().width() > 1.5F || actor.getDimensions().height() > .6F) return null;
        Vec3 base = actor.getCurrent().getPos();
        float width = Math.min(1, player.dimensions().width());
        if (!(width > 0 && player.dimensions().height() > 0)) return null;
        var world = session.world();
        var placementCollision = new ac.navro.anticheat.collision.CollisionPhysicsState();
        int y = (int) Math.floor(base.y);
        if (Math.abs(base.y - y) > 1.0E-5F) return null;
        for (int dy : new int[]{0, 1, -1}) for (Vec3 offset : horizontalOffsets(base, actor.getCurrent().getPrevPos())) {
            Vec3 at = base.add(offset.x, dy, offset.z);
            float radius = width * .5F;
            Box body = new Box(at.x - radius, at.y, at.z - radius,
                    at.x + radius, at.y + player.dimensions().height(), at.z + radius);
            int minX = (int) Math.floor(body.minX), maxX = (int) Math.floor(Math.nextDown(body.maxX));
            int minZ = (int) Math.floor(body.minZ), maxZ = (int) Math.floor(Math.nextDown(body.maxZ));
            if (!world.hasChunksAt(minX, minZ, maxX, maxZ, world.dimension())) return null;
            for (int cx = minX >> 4; cx <= maxX >> 4; cx++) for (int cz = minZ >> 4; cz <= maxZ >> 4; cz++)
                if (!world.areSectionsKnown(cx << 4, cz << 4, (int) Math.floor(body.minY) - 1,
                        (int) Math.floor(body.maxY))) return null;
            boolean liquid = false;
            for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++)
                if (world.fluidAt(x, (int) at.y, z, world.dimension()).type() != FluidState.Type.EMPTY)
                    liquid = true;
            if (liquid) continue;
            var shapes = world.collisionEntries(body.expand(.001F), world.dimension(), placementCollision);
            if (shapes.stream().anyMatch(entry -> entry.shape().intersects(body))) continue;
            Box support = body.offset(0, -.001F, 0);
            if (shapes.stream().anyMatch(entry -> entry.shape().intersects(support))) return at.up(.001F);
        }
        return null;
    }
}
