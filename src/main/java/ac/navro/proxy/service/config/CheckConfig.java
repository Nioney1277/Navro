package ac.navro.proxy.service.config;

public record CheckConfig(String prefix, int rewindHistory, boolean smoothSetback,
                          float acceptanceThreshold, float alertThreshold,
                          long maxLatencyWait, long maxBalanceAdvantage) {
    public CheckConfig {
        if (rewindHistory < 1 || rewindHistory > 4096 || !Float.isFinite(acceptanceThreshold)
                || acceptanceThreshold <= 0 || !Float.isFinite(alertThreshold) || alertThreshold < 0
                || maxLatencyWait < 1 || maxBalanceAdvantage < 0)
            throw new IllegalArgumentException("Invalid Navro check configuration");
    }
    public static CheckConfig defaults(boolean smooth, long maxBalance) {
        return new CheckConfig("&aNavro &7>&r ",20,smooth,1e-4F,0,15000,maxBalance);
    }
    public String formattedPrefix() { return prefix.replace('&','§'); }
}
