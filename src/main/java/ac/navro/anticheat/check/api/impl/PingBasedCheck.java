package ac.navro.anticheat.check.api.impl;

import ac.navro.anticheat.ack.LatencyTracker;
import ac.navro.anticheat.check.api.Check;
import ac.navro.anticheat.player.NavroPlayer;

public class PingBasedCheck extends Check {
    public PingBasedCheck(NavroPlayer player) { super(player); }
    public void onLatencyAccepted(LatencyTracker.Latency latency) { }
}
