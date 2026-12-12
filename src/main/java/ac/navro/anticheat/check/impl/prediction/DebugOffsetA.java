package ac.navro.anticheat.check.impl.prediction;

import ac.navro.anticheat.check.api.annotations.CheckInfo;
import ac.navro.anticheat.check.api.impl.OffsetHandlerCheck;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.PlayerSession;
import ac.navro.anticheat.player.PlayerSimulation;
import ac.navro.anticheat.util.math.Vec3;
import java.util.Locale;

@CheckInfo(name = "DebugOffset")
public final class DebugOffsetA extends OffsetHandlerCheck {
    private final PlayerSimulation prediction;

    public DebugOffsetA(NavroPlayer player, PlayerSimulation prediction) {
        super(player, prediction);
        this.prediction = prediction;
    }

    @Override
    public void onPredictionComplete(float offset) {
        PlayerSession session = prediction.session;
        PlayerSimulation player = prediction;
        if(!session.hasDebugSubscribers())return;
        float maxOffset=player.getMaxOffset();float eotOffset=session.player().hasClientVelocity()?player.unvalidatedTickEnd.distanceTo(player.velocity):0;
        Vec3 predicted=player.position.subtract(player.prevUnvalidatedPosition);
        Vec3 actual=player.unvalidatedPosition.subtract(player.prevUnvalidatedPosition);
        if(actual.length()<=1e-5&&offset<=maxOffset&&eotOffset<=maxOffset)return;
        session.sendDebug(true,String.format(Locale.ROOT,
                "§fDEBUGGER\n§7Offset: %.10f\nPrediction XYZ: %.10f %.10f %.10f\nActually XYZ: %.10f %.10f %.10f",
                offset,predicted.x,predicted.y,predicted.z,actual.x,actual.y,actual.z));
        String color=offset>maxOffset?"§c":offset>1e-5?"§6":"§a";
        if(player.inputPositionDistance(player.position)>maxOffset&&offset<maxOffset)color="§7";
        String prefix=session.commandPrefix()+"§3";
        session.sendDebug(false,prefix+color+"O:"+offset+", T: NORMAL, P: "+predicted.x+","+predicted.y+","+predicted.z+", pos="+player.position);
        boolean water=player.fluidPrediction.liquids!=null&&player.fluidPrediction.liquids.water().touching();
        session.sendDebug(false,prefix+color+"A: "+actual.x+","+actual.y+","+actual.z+", SPRINTING="+session.player().hasFlag(3)+", SNEAKING="+session.player().hasFlag(1)+", water="+water);
        session.sendDebug(false,prefix+"A EOT: "+player.velocity.toVector3f());
        if(session.player().hasClientVelocity())session.sendDebug(false,prefix+"EOT O: "+(eotOffset>1e-4?"§b":"§a")+eotOffset+","+player.unvalidatedTickEnd.toVector3f());
    }
    public record VehicleFrame(String type, long runtimeId, String status,
                               Vec3 predictedMovement, Vec3 actualMovement,
                               Vec3 predictedVelocity, Vec3 actualVelocity,
                               Float offset, Float yaw, Float reportedYaw) { }


    public static void publishVehicle(PlayerSession session, VehicleFrame frame) {
        if (!session.hasDebugSubscribers() || !session.player().checkEnabled(DebugOffsetA.class)) return;
        float limit = session.authInputPackets().simulation().maxOffset;
        String color = frame.offset() == null ? "§7" : frame.offset() > limit ? "§c" : "§a";
        Float eot = frame.predictedVelocity() == null ? null : frame.predictedVelocity().distanceTo(frame.actualVelocity());
        String vehicle = frame.type() + " #" + frame.runtimeId();
        session.sendDebug(true, "§fDEBUGGER\n§7Vehicle: " + vehicle + " (" + frame.status() + ")"
                + "\nOffset: " + scalar(frame.offset())
                + "\nPrediction XYZ: " + vector(frame.predictedMovement())
                + "\nActually XYZ: " + vector(frame.actualMovement())
                + "\nPredicted EOT XYZ: " + vector(frame.predictedVelocity())
                + "\nActually EOT XYZ: " + vector(frame.actualVelocity())
                + "\nEOT Offset: " + scalar(eot)
                + "\nYaw predicted/reported: " + scalar(frame.yaw()) + " / " + scalar(frame.reportedYaw()));
        String prefix = session.commandPrefix() + "§3";
        session.sendDebug(false, prefix + color + "Vehicle: " + vehicle + ", state=" + frame.status());
        session.sendDebug(false, prefix + color + "O: " + scalar(frame.offset()) + ", T: VEHICLE, P: "
                + vector(frame.predictedMovement()) + ", A: " + vector(frame.actualMovement()));
        session.sendDebug(false, prefix + "A EOT: " + vector(frame.predictedVelocity())
                + ", actual=" + vector(frame.actualVelocity()));
        session.sendDebug(false, prefix + "EOT O: " + scalar(eot) + ", yaw="
                + scalar(frame.yaw()) + "/" + scalar(frame.reportedYaw()));
    }

    private static String scalar(Float value) {
        return value == null || !Float.isFinite(value) ? "N/A" : String.format(Locale.ROOT, "%.10f", value);
    }
    private static String vector(Vec3 value) {
        return value == null ? "N/A" : String.format(Locale.ROOT, "%.10f %.10f %.10f", value.x, value.y, value.z);
    }

}
