package ac.navro.anticheat.collision;

import ac.navro.anticheat.compensated.world.CompensatedWorld;
import ac.navro.anticheat.data.block.NetworkBlockState;
import ac.navro.anticheat.data.block.NativeInteractionProperties;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.util.math.Box;
import java.util.Optional;


public final class OneWayBlockCollision {
    private OneWayBlockCollision() { }

    public static void inside(final PlayerSimulation player, final NetworkBlockState block,
                              final int x, final int y, final int z) {
        if (player.livePlayer.protocolVersion() != 618) return;
        player.collisionPhysics.insideOneWayShape(x, y, z,
                () -> doorShape(player.session.world(), block, x, y, z))
                .ifPresent(player.collisionPhysics::addInsideOneWay);
    }


    public static void toggled(final NavroPlayer player, final CompensatedWorld world,
                               final int x, final int y, final int z) {
        if (player.protocolVersion() != 618 || !known(world, x, y, z)) return;
        final var block = world.networkBlockState(world.getRawBlockAt(x, y, z, 0));
        if (block == null) return;
        final var properties = NativeInteractionProperties.forState(block);
        if (!properties.trapdoor() && !properties.fenceGate()) return;
        final var shapes = BedrockCollision.getCollisionBox(world, x, y, z, block, null);
        if (shapes == null || shapes.size() != 1 || !shapes.getFirst().isValid()) return;
        final Box shape = shapes.getFirst().offset(x, y, z);
        final Box actor = player.boundingBox();

        if (actor != null && actor.isValid() && actor.intersects(shape))
            player.collisionPhysics.addInsideOneWay(shape);
    }

    private static Optional<Box> doorShape(final CompensatedWorld world, final NetworkBlockState block,
                                          final int x, final int y, final int z) {
        if (block == null || !block.identifier().startsWith("minecraft:")
                || !block.identifier().endsWith("_door") || !known(world, x, y, z))
            return Optional.empty();
        final boolean top = block.booleanProperty("upper_block_bit", (block.blockData() & 8) != 0);
        final int otherY = y + (top ? -1 : 1);
        if (!known(world, x, otherY, z)) return Optional.empty();
        final var other = world.networkBlockState(world.getRawBlockAt(x, otherY, z, 0));
        if (other == null || !block.identifier().equals(other.identifier())
                || other.booleanProperty("upper_block_bit", (other.blockData() & 8) != 0) == top)
            return Optional.empty();

        final var first = BedrockCollision.getCollisionBox(world, x, y, z, block, null);
        final var second = BedrockCollision.getCollisionBox(world, x, otherY, z, other, null);
        if (first == null || first.size() != 1 || second == null || second.size() != 1
                || !first.getFirst().isValid() || !second.getFirst().isValid()) return Optional.empty();
        return Optional.of(first.getFirst().offset(x, y, z).union(second.getFirst().offset(x, otherY, z)));
    }

    private static boolean known(final CompensatedWorld world, final int x, final int y, final int z) {
        final var chunk = world.getChunk(x >> 4, z >> 4);
        return chunk != null && y >= world.getMinY() && y < world.getHeightY()
                && chunk.isCellKnown(x & 15, y, z & 15, 0);
    }
}
