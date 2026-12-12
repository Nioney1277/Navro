package ac.navro.anticheat.prediction.data;

import ac.navro.anticheat.collision.CollisionPhysicsState;
import ac.navro.anticheat.util.math.*;
import ac.navro.anticheat.util.math.Vec3;

import org.cloudburstmc.protocol.bedrock.data.*;

import java.util.*;

public record OmittedEndState(
        Vec3 velocity,
        Vec3 afterCollision,
        boolean horizontal,
        boolean vertical,
        boolean ground,
        CollisionPhysicsState.RuntimeSnapshot collision) {
    public OmittedEndState {
        velocity = velocity.clone();
        afterCollision = afterCollision.clone();
    }
}
