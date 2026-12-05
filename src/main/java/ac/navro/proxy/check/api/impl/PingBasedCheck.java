package ac.navro.proxy.check.api.impl;

import ac.navro.proxy.check.api.Check;
import ac.navro.proxy.player.PlayerState;
import ac.navro.proxy.common.util.LatencyUtil;

public class PingBasedCheck extends Check {
    public PingBasedCheck(PlayerState player) { super(player); }
    public void onLatencyAccepted(LatencyUtil.Latency latency) { }
}
