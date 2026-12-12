package ac.navro.anticheat.prediction.data;

import ac.navro.anticheat.util.math.*;
import ac.navro.anticheat.util.math.Box;
import ac.navro.anticheat.util.math.Vec3;

import org.cloudburstmc.protocol.bedrock.data.*;

import java.util.*;

public record OmittedVelocityFrame(
        long tick,
        long epoch,
        Vec3 position,
        Box box,
        Vec3 selected,
        List<OmittedEndState> candidates) {
    public OmittedVelocityFrame {
        position = position.clone();
        box = box.clone();
        selected = selected.clone();
        candidates = List.copyOf(candidates);
    }

    public List<ac.navro.anticheat.prediction.input.EndVelocityUncertainty.Range> ranges() {
        return ac.navro.anticheat.prediction.input.EndVelocityUncertainty.ranges(candidates);
    }
}
