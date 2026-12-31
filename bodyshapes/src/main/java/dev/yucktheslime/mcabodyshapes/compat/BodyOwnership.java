package dev.yucktheslime.mcabodyshapes.compat;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.neoforged.fml.ModList;

/** Conservative single-renderer policy. Never reset another body owner's pose or physics. */
public final class BodyOwnership {
    private BodyOwnership(){}
    public static boolean globallyDelegated(){
        var mods=ModList.get();
        if(mods==null)return false;
        if(mods.isLoaded("tensura_hearthwright"))return true;
        try{return dev.yucktheslime.mcabodyshapes.config.BodyShapeCommonConfig.EXTERNAL_BODY_OWNERS.get().stream().anyMatch(mods::isLoaded);}
        catch(IllegalStateException notLoaded){return false;}
    }
    public static boolean owns(Entity entity){
        if(entity==null||globallyDelegated())return false;
        var mods=ModList.get();
        return !(entity instanceof Player&&mods!=null&&mods.isLoaded("wildfire_gender"));
    }
}
