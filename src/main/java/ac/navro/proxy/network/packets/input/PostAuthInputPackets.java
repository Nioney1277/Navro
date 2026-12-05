package ac.navro.proxy.network.packets.input;

import ac.navro.proxy.common.data.input.TickData;
import ac.navro.proxy.network.packets.input.legacy.LegacyAuthInputPackets;
import ac.navro.proxy.player.PlayerState;
import ac.navro.proxy.network.session.SessionState;
import org.cloudburstmc.protocol.bedrock.packet.PlayerAuthInputPacket;

public final class PostAuthInputPackets {
    private PostAuthInputPackets() { }
    public static boolean onPacket(SessionState session, PlayerAuthInputPacket packet, boolean cancelled) {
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

    private static void resetTransientInput(SessionState session) {
        var context = session.authInputPackets().context();
        context.thisTickRiptideLevel = 0;
        context.riptideTickStartState = null;
        context.thisTickSpinAttack = false;
        context.thisTickOnGroundSpinAttack = false;
        session.player().doingInventoryAction = false;
        context.hasDepthStrider = false;
    }

    private static boolean trace(SessionState session, PlayerAuthInputPacket packet, boolean accepted, String reason) {
        var log = session.player().worldDiagnostics();
        if (log != null) log.event("post_input_cancelled", ac.navro.proxy.common.diagnostics.WorldCollisionDiagnostics.fields(
                "inputTick", packet.getTick(), "reason", reason, "position", String.valueOf(packet.getPosition()),
                "blockResync", session.player().tickSinceBlockResync));
        return accepted;
    }


    public static void finishInput(PlayerState player) {
        player.doingInventoryAction = false;
    }
}
