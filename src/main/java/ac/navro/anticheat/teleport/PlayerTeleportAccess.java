package ac.navro.anticheat.teleport;

import ac.navro.anticheat.player.PlayerSession;
import ac.navro.anticheat.player.data.MovementState;
import ac.navro.anticheat.util.math.Vec3;
import java.util.List;

public final class PlayerTeleportAccess implements MovementState.Teleports {
  private final PlayerSession session;public PlayerTeleportAccess(PlayerSession s){session=s;}
  public boolean isTeleporting(){return session.teleports().isTeleporting();}
  public void rewind(long tick){session.player().requestRewind(tick);}
  public List<Vec3> getTeleportStartVelocities(long tick){return session.teleportStartVelocities(tick);}
 }
