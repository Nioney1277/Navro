package ac.navro.proxy.prediction.collision;

import ac.navro.anticheat.util.math.Box;
import ac.navro.proxy.common.data.block.NetworkBlockState;

public record CollisionShapeEntry(Box shape, NetworkBlockState block) { }
