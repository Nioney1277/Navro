package ac.navro.anticheat.check.impl.prediction;
import ac.navro.anticheat.check.api.Check;
import ac.navro.anticheat.check.api.annotations.CheckInfo;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.data.MovementState;
import ac.navro.anticheat.util.math.Vec3;

@CheckInfo(name = "VehiclePrediction")
public final class VehicleOffset extends Check {
    private final MovementState sample;
    public VehicleOffset(NavroPlayer player, MovementState sample) {
        super(player);this.sample=sample;
    }
    public void check(float offset, Vec3 expected, Vec3 actual) {
        if (!Float.isFinite(offset) || offset<=sample.getMaxOffset() || offset<sample.alertThreshold
                || sample.tick<10 || sample.tickSinceBlockResync>0 || sample.sinceLoadingScreen<=5
                || sample.insideUnloadedChunk || sample.getTeleportUtil().isTeleporting()) return;
        fail("o: "+offset+", expected: "+expected.toVector3f()+", actual: "+actual.toVector3f());
    }
}
