package ac.navro.proxy.network.protocol.v282;


record ThirdPartyIdentity(String name, int platform) {
    static final ThirdPartyIdentity EMPTY = new ThirdPartyIdentity("", 0);
}
