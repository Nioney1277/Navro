package ac.navro.proxy.common.data.block;


public final class BlockDataProtocols {
    private static final java.util.Map<Integer,Integer> ALIASES = java.util.Map.ofEntries(
            java.util.Map.entry(422, 419),
            java.util.Map.entry(431, 428),
            java.util.Map.entry(475, 471),
            java.util.Map.entry(534, 527),
            java.util.Map.entry(545, 544),
            java.util.Map.entry(554, 544),
            java.util.Map.entry(557, 544),
            java.util.Map.entry(568, 567),
            java.util.Map.entry(686, 685));
    private BlockDataProtocols() { }
    public static int forProtocol(int protocol) { return ALIASES.getOrDefault(protocol,protocol); }
}
