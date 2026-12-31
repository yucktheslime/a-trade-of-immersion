package dev.yucktheslime.tradeofimmersion.integration;

import java.util.UUID;

/** A fictional-monster attitude, not a real-world race rule. Stable random-like assignment for each NPC. */
public final class MonsterAttitude {
    private MonsterAttitude() {}
    public static int initial(UUID npc) {
        // UUIDs already carry random entropy: stable through reloads and independent per NPC.
        long seed = npc.getMostSignificantBits() ^ Long.rotateLeft(npc.getLeastSignificantBits(), 19);
        seed ^= seed >>> 33; seed *= 0xff51afd7ed558ccdL;
        seed ^= seed >>> 33; seed *= 0xc4ceb9fe1a85ec53L;
        return (Math.floorMod(seed ^ (seed >>> 33), 3) - 1) * 2;
    }
    public static int update(int score, IntegrationObservation o) {
        int delta = !o.monsterOrigin() ? 0 : switch (o.kind()) {
            // Neither naming nor evolving is proof of good intent. Only witnessed behavior shifts a view.
            case HELPED -> 1;
            case ATTACKED -> -1;
            default -> 0;
        };
        return Math.max(-4, Math.min(4, score + delta));
    }
    public static String describe(int score) {
        return score < -1 ? "Wary of fantasy monsters, but judge individuals."
                : score > 1 ? "Welcoming toward fantasy monsters, but judge individuals."
                : "Neutral toward fantasy monsters; judge individuals.";
    }
}
