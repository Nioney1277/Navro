package ac.navro.anticheat.prediction.block;

import ac.navro.anticheat.collision.HistoricalCollisionAdapter;
import ac.navro.anticheat.collision.LandingBlockState;
import ac.navro.anticheat.collision.ProtocolCollisionWorld;
import ac.navro.anticheat.data.block.NetworkBlockState;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;
import org.cloudburstmc.math.vector.Vector3i;


public final class LandingBlockPhysics {
    private LandingBlockPhysics() { }


    public static boolean usesNativeCallbacks(int protocol) {
        return protocol == 282 || protocol == 291 || protocol == 313;
    }
    public record Contact(boolean known, Vector3i position, NetworkBlockState block) {
        public static Contact unknown() { return new Contact(false, null, null); }
    }
    public record CollisionResult(boolean known, StickyBlockPhysics.Restitution restitution) { }

    public static Contact contact(ProtocolCollisionWorld world, Box box, Vec3 nativePosition) {

        if (box == null || !box.isValid() || !scanCoordinate(box.minX)
                || !scanCoordinate(box.maxX + 1.0F) || !scanCoordinate(box.minZ)
                || !scanCoordinate(box.maxZ + 1.0F)
                || !scanCoordinate(box.minY + -0.2F)
                || !scanCoordinate(box.minY + -1.2F)) return Contact.unknown();
        int minX = floor(box.minX), maxX = floor(box.maxX + 1.0F);
        int minZ = floor(box.minZ), maxZ = floor(box.maxZ + 1.0F);
        int firstY = floor(box.minY + -0.2F);
        for (int down = 0; down < 4; down++) {
            int y = firstY - down;
            for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) {
                var sample = material(world, x, y, z);
                if (!sample.known()) return Contact.unknown();
                if (!air(sample.block())) return new Contact(true, Vector3i.from(x,y,z), sample.block());
            }
        }
        int specialY = floor(box.minY + -1.2F);
        for (int down = 0; down < 4; down++) {
            int y = specialY - down;
            for (int x = minX; x <= maxX; x++) for (int z = minZ; z <= maxZ; z++) {
                var sample = material(world, x, y, z);
                if (!sample.known()) return Contact.unknown();
                NetworkBlockState block = sample.block();
                Boolean special = specialSupport(block);
                if (special == null) return Contact.unknown();
                if (special) return new Contact(true, Vector3i.from(x,y,z), block);
            }
        }

        if (nativePosition == null || !scanCoordinate(nativePosition.x)
                || !scanCoordinate(nativePosition.y) || !scanCoordinate(nativePosition.z)) return Contact.unknown();
        var pos = Vector3i.from(floor(nativePosition.x), floor(nativePosition.y), floor(nativePosition.z));
        var sample = material(world, pos.getX(), pos.getY(), pos.getZ());
        return sample.known() ? new Contact(true, pos, sample.block()) : Contact.unknown();
    }

    private static LandingBlockState.Sample material(ProtocolCollisionWorld world, int x, int y, int z) {
        return world.collisionPhysics().landing().sample(x,y,z, () -> {
            if (world.world().dimension() != world.dimension()
                    || !world.world().isSectionKnown(x,y,z)) return LandingBlockState.Sample.unknown();
            var update = world.world().block(x,y,z,world.dimension(),0);
            if (update == null) return LandingBlockState.Sample.unknown();
            var state = world.world().networkBlockState(update.networkId());
            return state == null ? LandingBlockState.Sample.unknown() : new LandingBlockState.Sample(true,state);
        });
    }
    private static boolean air(NetworkBlockState block) {
        return block != null && (block.is("minecraft:air") || block.blockId() == 0);
    }
    private static Boolean specialSupport(NetworkBlockState block) {
        if (air(block)) return false;
        if (block.is("minecraft:fence") || block.is("minecraft:cobblestone_wall")) return true;
        var properties = block.bedrockProperties();

        if (properties == null || properties.nativePropertyMask() == null) return null;
        return (properties.nativePropertyMask() & 0x10L) != 0;
    }

    public static CollisionResult collide(ProtocolCollisionWorld world, Box finalBox,
                                            Vec3 nativePosition, Vec3 velocity,
                                            Vec3 requested, Vec3 resolved,
                                            boolean onGround, boolean sneaking) {
        boolean x = requested.x != resolved.x, y = requested.y != resolved.y, z = requested.z != resolved.z;
        Vec3 next = new Vec3(x ? 0 : velocity.x, velocity.y, z ? 0 : velocity.z);
        if (!y) return new CollisionResult(true, new StickyBlockPhysics.Restitution(next, null));
        Contact contact = contact(world, finalBox, nativePosition);
        if (!contact.known()) return new CollisionResult(false, null);
        NetworkBlockState block = contact.block();
        boolean slime = block != null && (block.is("minecraft:slime") || block.is("minecraft:slime_block") || block.blockId() == 165);
        boolean bed = block != null && (block.is("minecraft:bed") || block.blockId() == 26);
        if (!sneaking && (slime || bed)) {

            if (next.y < 0) next.y = bed ? Math.min(next.y * -0.75F, 0.75F) : -next.y;
        } else next.y = 0;
        if (onGround && slime && !sneaking && Math.abs(next.y) < 0.1F) {
            float scale = Math.abs(next.y) * 0.2F + 0.4F;
            next.x *= scale;
            next.z *= scale;
        }

        return new CollisionResult(true, new StickyBlockPhysics.Restitution(next, null));
    }





    public static CollisionResult collidePositioned(ProtocolCollisionWorld world,
            HistoricalCollisionAdapter.Result positioned, Vec3 velocity,
            Vec3 requested, boolean onGround, boolean sneaking) {
        if (world.world().protocolVersion() != 313 || positioned == null
                || !positioned.available() || positioned.move() == null
                || positioned.nextPosition() == null || !positioned.nextPosition().known())
            return new CollisionResult(false, null);
        Box finalBox = positioned.move().result().aabb;
        if (!finalBox.equals(positioned.nextPosition().physicalBox()))
            return new CollisionResult(false, null);
        return collide(world, finalBox, positioned.nextPosition().nativePosition(), velocity,
                requested, positioned.move().result().movement, onGround, sneaking);
    }
    private static boolean scanCoordinate(float value) {

        return Float.isFinite(value) && (double)value > (double)Integer.MIN_VALUE + 4
                && (double)value < (double)Integer.MAX_VALUE - 1;
    }
    private static int floor(float value) { return (int) Math.floor(value); }
}
