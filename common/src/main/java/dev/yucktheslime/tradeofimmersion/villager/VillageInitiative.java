package dev.yucktheslime.tradeofimmersion.villager;

import dev.yucktheslime.tradeofimmersion.budget.AiBudget;
import dev.yucktheslime.tradeofimmersion.budget.LlmQueue;
import dev.yucktheslime.tradeofimmersion.config.ToiConfig;
import dev.yucktheslime.tradeofimmersion.dialogue.DialogueNet;
import dev.yucktheslime.tradeofimmersion.memory.ConversationMemoryStore;
import dev.yucktheslime.tradeofimmersion.util.McaVillagerUtil;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.schedule.Activity;
import java.util.List;
import java.util.UUID;

/** Lightweight, opt-out local initiative. Uses real MCA state; no speech synthesis or model requests. */
public final class VillageInitiative {
    private static final VillageInitiativePolicy POLICY = new VillageInitiativePolicy();
    private static int cursor;
    private VillageInitiative() {}

    public static void notePlayerInput(UUID player) { POLICY.noteInput(player, System.currentTimeMillis()); }
    public static void forgetPlayer(UUID player) { POLICY.forgetPlayer(player); }
    public static void clear() { POLICY.clear(); cursor=0; }

    private static boolean enabled() {
        var cfg=ToiConfig.get();
        return cfg.enabled && cfg.villagerLocalAwareness && cfg.villagerAmbientInitiative;
    }
    private static boolean busy() {
        return LlmQueue.get().inFlight()>0 || LlmQueue.get().queued()>0;
    }
    private static boolean eligible(ServerPlayer p) { return p.isAlive() && !p.isSpectator() && !p.isSleeping(); }
    private static boolean available(VillagerEntityMCA v) {
        return AiBudget.isActive(v) && McaVillagerUtil.canTalk(v) && !v.isSleeping() && v.getTarget()==null
                && !v.getBrain().isActive(Activity.WORK) && !v.getBrain().isActive(Activity.REST)
                && !v.getBrain().isActive(Activity.PANIC) && !v.getBrain().isActive(Activity.RAID);
    }
    /** One nearby query for one round-robin player per ten seconds, even on a busy dedicated server. */
    public static void tick(MinecraftServer server) {
        if(!enabled() || server.getTickCount()%200!=0) return;
        List<ServerPlayer> players=server.getPlayerList().getPlayers();
        if(players.isEmpty()) return;
        ServerPlayer p=players.get(Math.floorMod(cursor++,players.size()));
        if(!eligible(p)) { POLICY.arrival(p.getUUID(),false); return; }
        var near=McaVillagerUtil.villagersNear(p,8);
        boolean entered=POLICY.arrival(p.getUUID(),!near.isEmpty());
        if(!entered || busy()) return;
        long now=System.currentTimeMillis();
        for(VillagerEntityMCA v:near.stream().limit(8).toList()) {
            if(!available(v) || !v.hasLineOfSight(p) || !p.hasLineOfSight(v)
                    || !POLICY.allowed(p.getUUID(),v.getUUID(),now,true,false)) continue;
            var profile=McaVillagerUtil.profile(v,p);
            if(profile.hearts()!=null && profile.hearts() < -25) continue;
            say(p,v,VillageInitiativePolicy.greeting(profile.hearts(),profile.personality(),v.level().getDayTime()),now,true);
            break;
        }
    }
    /** Called only with witnesses already accepted by VillagerScene, never on made-up world events. */
    public static void witnessedAttack(Entity victim,List<VillagerEntityMCA> witnesses) {
        if(!enabled() || busy() || !(victim.level() instanceof ServerLevel level)) return;
        long now=System.currentTimeMillis();
        for(VillagerEntityMCA v:witnesses) {
            if(!available(v)) continue;
            // Only a nearby visible player, prefer the one who was attacked. Do not broadcast globally.
            var players=level.players().stream().filter(VillageInitiative::eligible)
                    .filter(p->p.distanceToSqr(v)<=100)
                    .sorted(java.util.Comparator.<ServerPlayer>comparingInt(p->p==victim?0:1)
                            .thenComparingDouble(v::distanceToSqr)).limit(4).toList();
            for(ServerPlayer p:players) {
                if(!v.hasLineOfSight(p) || !p.hasLineOfSight(v)
                        || !POLICY.allowed(p.getUUID(),v.getUUID(),now,false,false)) continue;
                var profile=McaVillagerUtil.profile(v,p);
                if(profile.hearts()!=null && profile.hearts() < -25) continue;
                say(p,v,VillageInitiativePolicy.witnessedAttack(p==victim,profile.hearts(),profile.personality()),now,false);
                return; // at most one remark for this event
            }
        }
    }
    private static void say(ServerPlayer p,VillagerEntityMCA v,String text,long now,boolean greeting) {
        POLICY.spoken(p.getUUID(),v.getUUID(),now,greeting);
        String name=McaVillagerUtil.name(v);
        DialogueNet.deliver(p,v,name,text,DialogueNet.KIND_AMBIENT,"",Component.literal(name+": "+text));
        // This actually reached the specific player; retain it as ordinary conversation context.
        ConversationMemoryStore.get().append(v.getUUID(),name,p.getGameProfile().getName(),
                ConversationMemoryStore.Speaker.VILLAGER,text,v.level().getGameTime());
    }
}
