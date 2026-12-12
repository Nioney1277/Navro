package ac.navro.anticheat.collision;

import ac.navro.anticheat.data.block.NetworkBlockState;
import ac.navro.anticheat.util.math.Box;

public record CollisionShapeEntry(Box shape, NetworkBlockState block) { }
