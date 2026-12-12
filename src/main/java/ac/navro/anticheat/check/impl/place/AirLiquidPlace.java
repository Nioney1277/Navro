package ac.navro.anticheat.check.impl.place;

import ac.navro.anticheat.check.api.annotations.CheckInfo;
import ac.navro.anticheat.check.api.impl.PacketCheck;
import ac.navro.anticheat.data.vanilla.GameType;
import ac.navro.anticheat.player.NavroPlayer;
import ac.navro.anticheat.prediction.block.BlockPlacementPhysics;
import ac.navro.anticheat.util.block.BlockUtil;
import ac.navro.anticheat.util.diagnostics.WorldCollisionDiagnostics;
import java.util.Map;
import org.cloudburstmc.math.vector.Vector3i;
import org.cloudburstmc.protocol.bedrock.data.PlayerAuthInputData;
import org.cloudburstmc.protocol.bedrock.data.inventory.ItemData;
import org.cloudburstmc.protocol.bedrock.data.inventory.transaction.InventoryTransactionType;
import org.cloudburstmc.protocol.bedrock.packet.*;

@CheckInfo(name="AirLiquidPlace",requiresServerTick=true)
public final class AirLiquidPlace extends PacketCheck {
    public interface Context {
        boolean placeable(ItemData item);
        boolean validate(ItemData held,ItemData claimed);
        ItemData held();
        GameType serverGameType();
        boolean hadRecentPlacementSupport(Vector3i position);
        int clickedBlockId(Vector3i position);
        void restore(Vector3i position);
        void resendInventory();
        InventoryTransactionPacket embedded(PlayerAuthInputPacket input);
        default Map<String,Object> rejectionFacts(Vector3i position) { return Map.of(); }
        default void traceRejection(Map<String,Object> details) { }
    }
    private final Context context;
    public AirLiquidPlace(NavroPlayer player,Context context){super(player);this.context=context;}
    public void onInput(PlayerAuthInputPacket input,boolean cancelled) {
        if(cancelled)return;var data=context.embedded(input);
        if(data==null||data.getTransactionType()!=InventoryTransactionType.ITEM_USE||data.getActionType()!=0||!validPlacement(data))return;
        var held=context.held();if(!context.validate(held,data.getItemInHand()))return;
        if(reject(data,held,context.clickedBlockId(data.getBlockPosition()),"auth_input_precheck")) {
            input.setItemUseTransaction(null);input.getInputData().remove(PlayerAuthInputData.PERFORM_ITEM_INTERACTION);
        }
    }
    public boolean reject(InventoryTransactionPacket data,ItemData held,int clickedId) {
        return reject(data,held,clickedId,"transaction");
    }
    public boolean reject(InventoryTransactionPacket data,ItemData held,int clickedId,String source) {
        if(!player.checkEnabled(getClass())||!validPlacement(data)||!context.placeable(held)||player.isExempted()||context.serverGameType()==GameType.CREATIVE)return false;
        var pos=data.getBlockPosition();
        if(context.hadRecentPlacementSupport(pos)||!BlockPlacementPhysics.isAirOrLiquid(clickedId))return false;
        var details=WorldCollisionDiagnostics.fields(
                "source",source,"tick",player.tick(),"protocol",player.protocolVersion(),
                "position",pos.toString(),"adjacent",BlockUtil.getBlockPosition(pos,data.getBlockFace()).toString(),
                "face",data.getBlockFace(),"clickedId",clickedId,
                "clientPrediction",String.valueOf(data.getClientInteractPrediction()),
                "trigger",String.valueOf(data.getTriggerType()),"hotbarSlot",data.getHotbarSlot(),
                "held",itemDetails(held),"claimed",itemDetails(data.getItemInHand()),
                "claimedBlockNetworkId",data.getBlockDefinition()==null?null:data.getBlockDefinition().getRuntimeId(),
                "playerPosition",String.valueOf(data.getPlayerPosition()),"clickPosition",String.valueOf(data.getClickPosition()));
        details.putAll(context.rejectionFacts(pos));
        context.traceRejection(details);
        fail();context.restore(pos);context.restore(BlockUtil.getBlockPosition(pos,data.getBlockFace()));player.tickSinceBlockResync=5;
        context.resendInventory();return true;
    }
    private static Map<String,Object> itemDetails(ItemData item) {
        if(item==null)return Map.of();
        return WorldCollisionDiagnostics.fields(
                "identifier",item.getDefinition()==null?null:item.getDefinition().getIdentifier(),
                "networkId",item.getDefinition()==null?null:item.getDefinition().getRuntimeId(),
                "damage",item.getDamage(),"count",item.getCount(),
                "blockNetworkId",item.getBlockDefinition()==null?null:item.getBlockDefinition().getRuntimeId());
    }
    private boolean validPlacement(InventoryTransactionPacket data) {
        return data.getClientInteractPrediction()!=null&&data.getClientInteractPrediction().ordinal()!=0&&data.getBlockPosition()!=null
                &&data.getBlockFace()>=0&&data.getBlockFace()<=5&&context.placeable(data.getItemInHand());
    }
}
