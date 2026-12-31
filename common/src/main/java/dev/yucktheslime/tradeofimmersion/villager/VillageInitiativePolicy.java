package dev.yucktheslime.tradeofimmersion.villager;

import java.util.LinkedHashMap;
import java.util.UUID;

/** Small, world-scoped state for local initiative; no entity or model dependencies. */
public final class VillageInitiativePolicy {
    private static final int MAX_TRACKED = 1024;
    private static final long CHAT_QUIET_MS = 25_000, PLAYER_GAP_MS = 60_000, NPC_GAP_MS = 90_000,
            WORLD_GAP_MS = 8_000, GREETING_GAP_MS = 300_000;
    private final LinkedHashMap<UUID, Long> input = new LinkedHashMap<>(16, .75f, true);
    private final LinkedHashMap<UUID, Long> playerTalk = new LinkedHashMap<>(16, .75f, true);
    private final LinkedHashMap<UUID, Long> npcTalk = new LinkedHashMap<>(16, .75f, true);
    private final LinkedHashMap<UUID, Long> greeted = new LinkedHashMap<>(16, .75f, true);
    private final LinkedHashMap<UUID, Boolean> presence = new LinkedHashMap<>(16, .75f, true);
    private Long lastWorld;

    private static <V> void remember(LinkedHashMap<UUID,V> map, UUID key, V value) {
        map.put(key,value);
        while(map.size()>MAX_TRACKED) map.remove(map.keySet().iterator().next());
    }
    private static boolean elapsed(Long previous,long now,long gap) { return previous==null || now-previous>=gap; }

    public void noteInput(UUID player,long now) { remember(input,player,now); }
    public boolean arrival(UUID player,boolean near) {
        boolean was = Boolean.TRUE.equals(presence.get(player));
        remember(presence,player,near);
        return near && !was;
    }
    public boolean allowed(UUID player,UUID npc,long now,boolean greeting,boolean busy) {
        return !busy && elapsed(input.get(player),now,CHAT_QUIET_MS)
                && elapsed(playerTalk.get(player),now,PLAYER_GAP_MS)
                && elapsed(npcTalk.get(npc),now,NPC_GAP_MS)
                && elapsed(lastWorld,now,WORLD_GAP_MS)
                && (!greeting || elapsed(greeted.get(player),now,GREETING_GAP_MS));
    }
    public void spoken(UUID player,UUID npc,long now,boolean greeting) {
        remember(playerTalk,player,now); remember(npcTalk,npc,now); lastWorld=now;
        if(greeting) remember(greeted,player,now);
    }
    public void clear() { input.clear(); playerTalk.clear(); npcTalk.clear(); greeted.clear(); presence.clear(); lastWorld=null; }
    public void forgetPlayer(UUID player) { presence.remove(player); input.remove(player); }

    /** Brief in-character remarks informed by actual relationship and time only. */
    static String greeting(Integer hearts,String personality,long dayTime) {
        if (hearts != null && hearts >= 75) return "It's good to see you again.";
        if (hearts != null && hearts >= 25) return "Hey, good to see you.";
        if (personality.contains("shy") || personality.contains("gloom")) return "Oh. Hello.";
        long time=Math.floorMod(dayTime,24000);
        return time<6000 ? "Good morning." : time<12000 ? "Hello there." : time<14000 ? "Good evening." : "Hello. It's late.";
    }
    static String witnessedAttack(boolean addressed,Integer hearts,String personality) {
        if (addressed && hearts != null && hearts >= 25) return "Are you all right? I saw that attack.";
        if (personality.contains("brave")) return "Watch out! Stay alert.";
        if (personality.contains("shy") || personality.contains("gloom")) return "That was frightening.";
        return "Careful! I saw an attack nearby.";
    }
}
