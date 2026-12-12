package ac.navro.proxy.nethernet;


public final class NetherNetAdapter {
    private NetherNetAdapter() { }

    public static void main(String[] args) throws Exception {
        ac.navro.proxy.config.JvmMemoryLimit.apply(NetherNetAdapter.class.getName(), args);
        NetherNetInspectServer.main(args);
    }
}
