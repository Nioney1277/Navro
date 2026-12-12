package ac.navro.anticheat.packets.input;
import ac.navro.anticheat.data.input.TickData;
import ac.navro.anticheat.packets.input.legacy.LegacyAuthInputPackets;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.player.PlayerSession;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

public final class PostAuthInputPackets {
    private PostAuthInputPackets() { }
    public static boolean onPacket(PlayerSession session, PlayerAuthInputPacket packet, boolean cancelled) {
        var player = session.player();
        if (player.isExempted()) return !cancelled;
        player.finishInput();
        if (player.deferClientStateChecks()) {
            if (!cancelled) session.teleports().getAuthInputHistory().put(player.tick(), TickData.capture(session, packet));
            resetTransientInput(session);
            session.pollRewindHistory();
            return !cancelled;
        }
        if (!session.spawned()) return trace(session, packet, false, "not_spawned");
        if (session.awaitingBackendSpawnPosition()) return trace(session, packet, false, "awaiting_backend_spawn_position");


        if (player.awaitingRespawnHealth()) return trace(session, packet, false, "awaiting_respawn_health");

        if(!cancelled)session.teleports().getAuthInputHistory().put(player.tick(), TickData.capture(session, packet));
        resetTransientInput(session);

        var pendingTarget = player.vehicleData == null ? session.teleports().pendingTeleportPosition() : null;
        if (pendingTarget != null) packet.setPosition(pendingTarget.toVector3f());
        else if (player.movementPredictionEnabled())
            packet.setPosition(player.movementPacketPosition(session.playerYOffset()).toVector3f());
        LegacyAuthInputPackets.correctInputData(player, packet);
        if (session.teleports().isHardTeleporting()) return trace(session, packet, false, "hard_teleport");
        if (session.teleports().isTeleporting()) return !cancelled;
        if (player.tickSinceBlockResync > 0) player.tickSinceBlockResync--;
        session.pollRewindHistory();
        return !cancelled;
    }

    private static void resetTransientInput(PlayerSession session) {
        var context = session.authInputPackets().simulation();
        context.thisTickRiptideLevel = 0;
        context.riptideTickStartState = null;
        context.thisTickSpinAttack = false;
        context.thisTickOnGroundSpinAttack = false;
        session.player().doingInventoryAction = false;
        context.hasDepthStrider = false;
    }

    private static boolean trace(PlayerSession session, PlayerAuthInputPacket packet, boolean accepted, String reason) {
        var log = session.player().worldDiagnostics();
        if (log != null) log.event("post_input_cancelled", ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics.fields(
                "inputTick", packet.getTick(), "reason", reason, "position", String.valueOf(packet.getPosition()),
                "blockResync", session.player().tickSinceBlockResync));
        return accepted;
    }


    public static void finishInput(NavroPlayer player) {
        player.doingInventoryAction = false;
    }
}
