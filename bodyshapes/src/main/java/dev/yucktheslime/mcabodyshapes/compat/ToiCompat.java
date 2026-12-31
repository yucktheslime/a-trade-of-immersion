package dev.yucktheslime.mcabodyshapes.compat;

import dev.yucktheslime.mcabodyshapes.McaBodyShapes;
import dev.yucktheslime.mcabodyshapes.body.BustModels;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.neoforged.fml.ModList;
import java.lang.reflect.*;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;

/** Optional, failure-closed bridge to TOI. No class of TOI is resolved when it is absent.
 * Methods used in render/tick paths are looked up once, not each frame. */
public final class ToiCompat {
    private ToiCompat(){}
    public static boolean installed(){return ModList.get()!=null&&ModList.get().isLoaded("tradeofimmersion");}
    private static final String ROOT="dev.yucktheslime.tradeofimmersion.";
    private static final class Common {
        static final Class<?> COMPANION=clazz("entity.CompanionEntity");
        static final Method ELIGIBLE=method("body.CompanionShapeEligibility","isShapeable",Entity.class);
        static final Method PROGRESS=method("life.pregnancy.Pregnancies","progressOf",MinecraftServer.class,UUID.class);
        static final Method WRITE=method("life.pregnancy.Pregnancies","setProgress",Entity.class,double.class);
    }
    private static final class Client {
        static final Field PROGRESS=field("life.LifeNet","clientProgress");
        static final Method EDITS=method("body.ClientCompanionBodies","get",UUID.class);
        static final Field GENES=field("body.CompanionBodyData","genes");
        static final Field OVERRIDE=field("client.CompanionBodyClient","breastGeneOverride");
    }
    private static Class<?> clazz(String path){try{return Class.forName(ROOT+path);}catch(Throwable t){return null;}}
    private static Method method(String type,String name,Class<?>... args){try{return clazz(type).getMethod(name,args);}catch(Throwable t){return null;}}
    private static Field field(String type,String name){try{return clazz(type).getField(name);}catch(Throwable t){return null;}}
    public static boolean isCompanion(Entity e){return installed()&&e!=null&&Common.COMPANION!=null&&Common.COMPANION.isInstance(e);}
    public static boolean isShapeable(Entity e){
        try{return isCompanion(e)&&Boolean.TRUE.equals(Common.ELIGIBLE.invoke(null,e));}catch(Throwable t){return false;}
    }
    public static boolean explicitBreastEdit(LivingEntity e){
        if(!isCompanion(e)||!e.level().isClientSide)return false;
        try{Object edit=Client.EDITS.invoke(null,e.getUUID());return edit!=null&&((Map<?,?>)Client.GENES.get(edit)).containsKey("Breast");}catch(Throwable t){return false;}
    }
    public static float progress(LivingEntity e){
        if(!installed()||e==null)return 0;
        try{
            Object v=e.level() instanceof ServerLevel l?Common.PROGRESS.invoke(null,l.getServer(),e.getUUID()):((Map<?,?>)Client.PROGRESS.get(null)).get(e.getUUID());
            return v instanceof Number n?n.floatValue():0;
        }catch(Throwable t){return 0;}
    }
    public static boolean writePregnancy(LivingEntity e,float p){
        try{return installed()&&Boolean.TRUE.equals(Common.WRITE.invoke(null,e,(double)p));}catch(Throwable t){return false;}
    }
    public static void installClient(){
        if(!installed()||BodyOwnership.globallyDelegated())return;
        try{
            if(Client.OVERRIDE!=null)Client.OVERRIDE.set(null,(Function<LivingEntity,Float>)BustModels::companionGene);
            if(ModList.get().isLoaded("mcabp"))Class.forName("dev.yucktheslime.mcabodyshapes.compat.toi.McabpHooks").getMethod("install").invoke(null);
        }catch(Throwable t){McaBodyShapes.LOGGER.warn("Optional TOI body compatibility unavailable",t);}
    }
}
