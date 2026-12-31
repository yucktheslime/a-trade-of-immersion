package dev.yucktheslime.tradeofimmersion.villager;

import dev.yucktheslime.tradeofimmersion.budget.AiBudget;
import dev.yucktheslime.tradeofimmersion.config.ToiConfig;
import dev.yucktheslime.tradeofimmersion.memory.NpcMemoryStore;
import dev.yucktheslime.tradeofimmersion.util.McaVillagerUtil;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import net.minecraft.server.level.ServerLevel;
import java.util.*;

/** Local world facts for real MCA villagers. Called only for events or requested turns, never every tick. */
public final class VillagerScene {
    private VillagerScene() {}
    private static String clip(String s,int n){return s.length()<=n?s:s.substring(0,n);}
    public static void observe(Entity eventAt,String type,String observation){
        ToiConfig cfg=ToiConfig.get();
        if(!cfg.enabled||!cfg.villagerLocalAwareness||!(eventAt.level() instanceof ServerLevel))return;
        int count=0, inspected=0;
        List<VillagerEntityMCA> witnesses=new ArrayList<>(6);
        if(eventAt instanceof VillagerEntityMCA self&&self.isAlive()&&AiBudget.isActive(self)&&type.equals("attack")){
            NpcMemoryStore.get().event(self.getUUID(),"experienced_"+type,clip(observation,240));count++;
        }
        for(VillagerEntityMCA v:McaVillagerUtil.villagersNear(eventAt,Math.min(16,Math.max(1,cfg.eventAwarenessRadius)))){
            if(count>=6||inspected++>=18)break;
            if(!AiBudget.isActive(v)||v.isSleeping()||!v.hasLineOfSight(eventAt))continue;
            NpcMemoryStore.get().event(v.getUUID(),"witnessed_"+type,clip(observation,240));count++;
            witnesses.add(v);
        }
        if(type.equals("attack")&&!witnesses.isEmpty()) VillageInitiative.witnessedAttack(eventAt,witnesses);
    }
    public record Snapshot(String scene,List<String> observations,dev.yucktheslime.tradeofimmersion.integration.IntegrationContext integration){
        public String prompt(){
            StringBuilder p=new StringBuilder("Current surroundings (observed, not guesses): ").append(scene).append("\n");
            if(!observations.isEmpty())p.append("Things you personally witnessed earlier:\n- ").append(String.join("\n- ",observations)).append("\n");
            p.append(integration.prompt());
            return p.append("Use only when relevant; do not invent unseen events or claim a task was completed.\n\n").toString();
        }
        public void context(Map<String,String> ctx){
            integration.context(ctx);
            if(ctx.size()<10)ctx.put("local_scene",clip(scene,200));
            if(!observations.isEmpty()&&ctx.size()<10)ctx.put("observed_events",clip(String.join(" | ",observations),200));
        }
    }
    public static Snapshot snapshot(VillagerEntityMCA v,String query){
        long day=Math.floorMod(v.level().getDayTime(),24000);
        String time=day<1000?"dawn":day<6000?"morning":day<12000?"afternoon":day<13500?"dusk":"night";
        String weather=v.level().isThundering()?"thunder":v.level().isRaining()?"rain":"clear";
        String biome=v.level().getBiome(v.blockPosition()).unwrapKey().map(k->k.location().getPath().replace('_',' ')).orElse("unknown biome");
        List<String> people=new ArrayList<>(),danger=new ArrayList<>();
        if(v.level() instanceof ServerLevel level){
            var near=level.getEntities(v,v.getBoundingBox().inflate(12),e->e.isAlive()&&(e instanceof Player||e instanceof VillagerEntityMCA||e instanceof Enemy));
            near.sort(Comparator.comparingDouble(v::distanceToSqr));
            // Keep the work bounded even in a crowded market or mob farm.
            for(Entity e:near.stream().limit(14).toList()){
                if(v.distanceToSqr(e)>144||!v.hasLineOfSight(e))continue;
                if(e instanceof Enemy&&danger.size()<3)danger.add(clip(e.getName().getString(),48));
                else if((e instanceof Player||e instanceof VillagerEntityMCA)&&people.size()<4)people.add(clip(e.getName().getString(),48));
            }
        }
        String scene=time+", "+weather+", "+biome+"; health "+Math.round(v.getHealth())+"/"+Math.round(v.getMaxHealth())
                +"; visible people: "+(people.isEmpty()?"none":String.join(", ",people))
                +"; visible danger: "+(danger.isEmpty()?"none":String.join(", ",danger));
        List<String> observations=NpcMemoryStore.get().recallEvents(v.getUUID(),query,5).stream()
                .filter(l->l.who().startsWith("witnessed_")||l.who().startsWith("experienced_")).map(l->clip(l.text(),160)).toList();
        return new Snapshot(scene,observations,dev.yucktheslime.tradeofimmersion.integration.IntegrationContext.forNpc(v.getUUID(),query));
    }
}
