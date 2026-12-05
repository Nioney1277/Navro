package ac.navro.proxy.service.permission;

import ac.navro.proxy.player.PlayerState;
import org.cloudburstmc.protocol.bedrock.data.PlayerPermission;
import org.cloudburstmc.protocol.bedrock.packet.*;

public final class ProtocolPermissions {
    private volatile boolean operator;
    public boolean isOperator(){return operator;}
    public void observe(PlayerState player,BedrockPacket packet){
        if(packet instanceof StartGamePacket){operator=false;return;}
        if(packet instanceof UpdateAbilitiesPacket p&&p.getUniqueEntityId()==player.uniqueId()){

            operator=p.getPlayerPermission()==PlayerPermission.OPERATOR
                    ||p.getCommandPermission()!=null&&p.getCommandPermission().ordinal()==1;
        }else if(packet instanceof AdventureSettingsPacket p&&p.getUniqueEntityId()==player.uniqueId()){
            operator=p.getPlayerPermission()==PlayerPermission.OPERATOR
                    ||p.getCommandPermission()!=null&&p.getCommandPermission().ordinal()==1;
        }
    }
}
