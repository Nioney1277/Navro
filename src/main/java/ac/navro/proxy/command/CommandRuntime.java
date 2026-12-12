package ac.navro.proxy.command;
import ac.navro.anticheat.config.*;
import ac.navro.anticheat.config.CheckConfig;
import ac.navro.anticheat.config.CommandSource;
import ac.navro.anticheat.config.ConfigLoader;
import ac.navro.anticheat.config.MessageConfig;
import ac.navro.anticheat.config.PunishmentConfig;
import ac.navro.anticheat.config.RuntimeConfiguration;
import ac.navro.anticheat.player.PlayerSession;
import ac.navro.anticheat.punishment.PunishmentManager;
import java.nio.file.Path;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public final class CommandRuntime {
    public record Target(UUID identity,PlayerSession state) { }
    private final Map<UUID,Target> targets=new ConcurrentHashMap<>();
    private final Path configFile;
    private final DebugSubscriptions debugSubscriptions;
    private final Map<UUID,java.util.function.Consumer<String>> debugRecipients=new ConcurrentHashMap<>();
    private CheckConfig defaults;
    private volatile RuntimeConfiguration settings;
    private final Map<PlayerSession,PunishmentManager> punishments=new ConcurrentHashMap<>();
    private final java.util.function.LongSupplier clock;
    private Runnable permissionReload=()->{};
    public void setPermissionReload(Runnable reload) { permissionReload=Objects.requireNonNull(reload); }
    public CommandRuntime(Path file, boolean smooth, long maxBalance) {
        this(file,smooth,maxBalance,System::currentTimeMillis);
    }
    public CommandRuntime(Path file, boolean smooth, long maxBalance,java.util.function.LongSupplier clock) {
        this.clock=clock;configFile=file;defaults=CheckConfig.defaults(smooth,maxBalance);
        debugSubscriptions=new DebugSubscriptions(file.resolveSibling("debug-subscriptions.json"));
        debugRecipients.put(ac.navro.anticheat.alert.AlertManager.CONSOLE_UUID,System.out::println);
        settings=new RuntimeConfiguration(defaults,MessageConfig.defaults(defaults.prefix()),PunishmentConfig.defaults());
        try { settings=ConfigLoader.loadAll(configFile,defaults); }
        catch(java.io.IOException e) { System.err.println(e.getMessage()); }
    }
    public CheckConfig config() { return settings.checks(); }
    public PunishmentConfig punishmentConfig() { return settings.punishments(); }
    public CommandSource commandSource() { return settings.commandSource(); }
    public void bridgeCommand(PlayerSession caller, String action, String target, java.util.function.Consumer<String> reply) {
        if (caller.commandSource()!=CommandSource.BRIDGE || !Set.of("debug","debug2","reload","proxyping").contains(action)) return;
        var senderTarget=targets.values().stream().filter(t->t.state()==caller).findFirst().orElse(null);
        if(senderTarget==null)return;
        NavroCommand.execute(target.isEmpty()?List.of(action):List.of(action,target),new NavroCommand.Sender(){
            public UUID identity(){return senderTarget.identity();}
            public String name(){return caller.player().getName();}

            public boolean hasPermission(String node){return node.equals(action.equals("reload")?"navro.reload":action.equals("proxyping")?"navro.proxyping":"navro.debug");}
            public void sendMessage(String message){reply.accept(message);}
        },null,this);
    }
    public MessageConfig messages() { return settings.messages(); }
    public String message(String key,Map<String,?> values){return settings.messages().format(key,values);}
    public void useStartupDefaults(boolean smooth,long maxBalance) {
        defaults=CheckConfig.defaults(smooth,maxBalance);
        try { settings=ConfigLoader.loadAll(configFile,defaults); }
        catch(java.io.IOException e) { System.err.println(e.getMessage()); }
    }
    public String reload() throws java.io.IOException {
        RuntimeConfiguration loaded=ConfigLoader.loadAll(configFile,defaults);
        permissionReload.run();settings=loaded;return loaded.checks().toString();
    }
    public void violation(PlayerSession session,ac.navro.anticheat.check.api.CheckViolation violation) {
        RuntimeConfiguration snapshot=settings;
        if(!snapshot.punishments().isEnabled(violation.key(),violation.baseName(),violation.displayName()))return;
        var values=new HashMap<String,Object>();
        values.put("player",session.player().getName());values.put("check_name",violation.displayName());
        values.put("check",violation.key());values.put("check_vl",violation.checkVl());
        values.put("experimental",violation.experimental()?" (Experimental)":"");
        values.put("verbose",violation.verbose());values.put("message",violation.legacyMessage());
        punishments.computeIfAbsent(session,ignored->new PunishmentManager()).record(snapshot,violation,clock.getAsLong(),(command,count)->{
            values.put("vl",count);
            switch(command.action()) {
                case ALERT -> session.player().formattedAlert(snapshot.messages().format("alerts-format",values));
                case LOG -> session.player().punishmentLog(snapshot.messages().format("alerts-format",values));
                case KICK -> session.player().requestDisconnect(command.text().isBlank()
                        ?snapshot.messages().format("kick-message",values):snapshot.messages().render(command.text(),values));
            }
        });
    }
    public synchronized void attach(UUID id,PlayerSession state,java.util.function.Consumer<String> recipient) {
        debugRecipients.put(id,recipient);
        attach(id,state);
    }
    public synchronized void attach(UUID id,PlayerSession state) {
        var previous=targets.put(id,new Target(id,state));
        if(previous!=null&&previous.state()!=state)previous.state().clearDebugSubscriptions();
        state.setCommandRuntime(this);
        restoreDebugSubscriptions();
    }
    public synchronized void detach(UUID id,PlayerSession state) {
        boolean removed=targets.remove(id,new Target(id,state));state.clearDebugSubscriptions();
        punishments.remove(state);
        if(!removed)return;

        debugRecipients.remove(id);
        targets.values().forEach(t->t.state().removeDebugSubscriber(id));
    }
    public synchronized boolean toggleDebugSubscription(boolean second,UUID observer,Target target,java.util.function.Consumer<String> recipient)
            throws java.io.IOException {
        boolean enabled=debugSubscriptions.toggle(observer,target.identity(),second);
        debugRecipients.putIfAbsent(observer,recipient);

        targets.values().forEach(t->t.state().removeDebugSubscriber(observer));
        restoreDebugSubscriptions();
        return enabled;
    }
    private void restoreDebugSubscriptions() {
        for(var subscription:debugSubscriptions.entries()) {
            var target=targets.get(subscription.target());
            var recipient=debugRecipients.get(subscription.observer());
            if(target!=null&&recipient!=null)
                target.state().setDebugSubscriber(subscription.second(),subscription.observer(),recipient);
        }
    }
    public Target find(String name) {
        return targets.values().stream().filter(t->t.state().player().getName().equalsIgnoreCase(name)).findFirst().orElse(null);
    }
}
