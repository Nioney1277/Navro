package ac.navro.proxy.command;
import ac.navro.anticheat.alert.AlertManager;
import java.util.*;
import org.cloudburstmc.protocol.bedrock.data.command.*;
import org.cloudburstmc.protocol.bedrock.packet.AvailableCommandsPacket;

public final class NavroCommand {
    public static final Set<String> NAMES = Set.of("navro", "navro:navro");
    private NavroCommand() { }
    public interface Sender {
        UUID identity();
        boolean hasPermission(String node);
        void sendMessage(String message);
        default boolean isPlayer() { return !AlertManager.CONSOLE_UUID.equals(identity()); }
        default String name() { return ""; }
    }
    public static Set<String> advertise(AvailableCommandsPacket packet) {

        packet.getCommands().removeIf(c->"navro".equalsIgnoreCase(c.getName())
                ||c.getName().toLowerCase(Locale.ROOT).endsWith(":navro"));
        packet.getCommands().add(new CommandData("navro","Navro anticheat management",Set.of(),
                CommandPermission.ANY,null,List.of(),new CommandOverloadData[]{
                overload("NavroSubcommand",List.of("alert","reload"),true,false),
                overload("NavroDebug",List.of("debug","debug2"),false,true),
                overload("NavroPing",List.of("proxyping"),false,false)}));
        return NAMES;
    }

    private static CommandOverloadData overload(String enumName,List<String> names,boolean optional,boolean requirePlayer) {
        var subcommand=new CommandParamData();subcommand.setName("subcommand");subcommand.setOptional(optional);
        var values=new LinkedHashMap<String,Set<CommandEnumConstraint>>();
        for(String name:names)values.put(name,Set.of());
        subcommand.setEnumData(new CommandEnumData(enumName,values,false));
        if(optional)return new CommandOverloadData(false,new CommandParamData[]{subcommand});
        var player=new CommandParamData();player.setName("player");player.setType(CommandParam.STRING);player.setOptional(!requirePlayer);
        return new CommandOverloadData(false,new CommandParamData[]{subcommand,player});
    }

    public static Set<String> unclaimedNames(AvailableCommandsPacket packet) {
        var proxyNames = new HashSet<>(NAMES);
        for (var command : packet.getCommands()) {
            proxyNames.remove(command.getName().toLowerCase(Locale.ROOT));
            var aliases = command.getAliases();
            if (aliases != null) aliases.getValues().keySet().forEach(alias -> proxyNames.remove(alias.toLowerCase(Locale.ROOT)));
        }
        return Set.copyOf(proxyNames);
    }
    public static boolean handle(String command,Sender sender,AlertManager manager,CommandRuntime runtime) {
        return handle(command, sender, manager, runtime, NAMES);
    }

    public static boolean handle(String command,Sender sender,AlertManager manager,CommandRuntime runtime,Set<String> names) {
        if(command==null)return false;
        var args=CommandArguments.parseArguments(command.startsWith("/")?command.substring(1):command);
        if(args.isEmpty()||!names.contains(args.get(0).toLowerCase(Locale.ROOT)))return false;
        args.remove(0);
        return execute(args,sender,manager,runtime);
    }

    public static boolean execute(List<String> args,Sender sender,AlertManager manager,CommandRuntime runtime) {
        if(args.isEmpty()){usage(sender,manager,runtime);return true;}
        String sub=args.get(0);
        if("proxyping".equalsIgnoreCase(sub)) {
            if(!permission(sender,"navro.proxyping",manager,runtime))return true;
            if(args.size()>2||args.size()<2&&!sender.isPlayer()) {
                reply(sender,manager,runtime,"usage",Map.of("usage","proxyping [player]"));return true;
            }
            var target=runtime.find(args.size()==2?args.get(1):sender.name());
            if(target==null){reply(sender,manager,runtime,"player-not-found",Map.of());return true;}
            var state=target.state();long rtt=state.player().getLatencyTracker().lastClientRoundTripNanos();
            reply(sender,manager,runtime,"proxyping",Map.of("player",state.player().getName(),
                    "upstream",state.forwardingLatency().sample(false).display(),"downstream",state.forwardingLatency().sample(true).display(),
                    "rtt",rtt<0?"暂无样本":String.format(Locale.ROOT,"%.2f ms",rtt/1_000_000D)));
            return true;
        }
        if("alert".equalsIgnoreCase(sub)) {
            if(!permission(sender,"navro.alert",manager,runtime))return true;
            boolean enabled=!manager.hasAlert(sender.identity());
            if(!manager.setAlert(sender.identity(),enabled))reply(sender,manager,runtime,"alerts-save-failed",Map.of());
            else reply(sender,manager,runtime,enabled?"alerts-enabled":"alerts-disabled",Map.of());
            return true;
        }
        if("reload".equalsIgnoreCase(sub)) {
            if(!permission(sender,"navro.reload",manager,runtime))return true;
            try { String config=runtime.reload();reply(sender,manager,runtime,"reloaded",Map.of("config",config)); }
            catch(java.io.IOException e) { reply(sender,manager,runtime,"reload-failed",Map.of("error",e.getMessage())); }
            return true;
        }
        if("debug".equalsIgnoreCase(sub)||"debug2".equalsIgnoreCase(sub)) {
            if(!permission(sender,"navro.debug",manager,runtime))return true;
            boolean second="debug2".equalsIgnoreCase(sub);String mode=second?"debug2":"debug";
            if(args.size()!=2 || args.get(1).isBlank()) {
                reply(sender,manager,runtime,"usage",Map.of("usage",mode+" <player>"));return true;
            }
            String name=args.get(1);var target=runtime.find(name);
            if(target==null){reply(sender,manager,runtime,"player-not-found",Map.of());return true;}
            try {
                boolean enabled=runtime.toggleDebugSubscription(second,sender.identity(),target,sender::sendMessage);
                reply(sender,manager,runtime,enabled?"debug-enabled":"debug-disabled",Map.of("mode",mode,"player",target.state().player().getName()));
            } catch(java.io.IOException error) {
                reply(sender,manager,runtime,"debug-save-failed",Map.of());
            }
            return true;
        }
        reply(sender,manager,runtime,"unknown-subcommand",Map.of());usage(sender,manager,runtime);return true;
    }
    private static boolean permission(Sender sender,String node,AlertManager manager,CommandRuntime runtime) {
        if(sender.hasPermission(node))return true;
        reply(sender,manager,runtime,"no-permission",Map.of());return false;
    }
    private static void usage(Sender sender,AlertManager manager,CommandRuntime runtime) {
        for(String line:List.of("alert","reload","debug <player>","debug2 <player>","proxyping [player]"))
            reply(sender,manager,runtime,"usage",Map.of("usage",line));
    }
    private static void reply(Sender sender,AlertManager manager,CommandRuntime runtime,String key,Map<String,?> values) {
        sender.sendMessage(runtime==null?ac.navro.anticheat.config.MessageConfig.defaults(manager.getPrefix()).format(key,values)
                :runtime.message(key,values));
    }
}
