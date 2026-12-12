package ac.navro.anticheat.compensated.world;

import ac.navro.anticheat.data.block.NetworkBlockStateRegistry.RuntimePalette;
import ac.navro.anticheat.packets.server.ServerChunkPackets;
import ac.navro.anticheat.player.NavroPlayer;

import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.packet.*;


public final class ServerBlockCache {
    public record Blocks(int layerZero, int layerOne) {}

    private final CompensatedWorld world = new CompensatedWorld();
    private final ServerChunkPackets packets = new ServerChunkPackets(new NavroPlayer(), world);
    private long generation;

    public void setProtocolVersion(int protocol) {
        world.setProtocolVersion(protocol);
    }

    public void setRuntimeBlockPalette(RuntimePalette palette) {
        world.setRuntimeBlockPalette(palette);
    }

    public long generation() {
        return generation;
    }

    public void clear() {
        generation++;
        packets.resetPalette();
        world.clear();
    }

    public void observe(BedrockPacket packet) {
        if (packet instanceof StartGamePacket start) {
            generation++;
            packets.resetPalette();
            world.apply(start);
        } else if (packet instanceof ChangeDimensionPacket change) {
            generation++;
            world.changeDimension(change.getDimension());
        } else {
            packets.onPacket(packet);
        }
    }

    public Blocks at(Vector3i position) {
        int x = position.getX(), y = position.getY(), z = position.getZ();
        if (y < world.getMinY() || y >= world.getHeightY() || !world.isSectionKnown(x, y, z))
            return null;
        return new Blocks(world.getRawBlockAt(x, y, z, 0), world.getRawBlockAt(x, y, z, 1));
    }
}
