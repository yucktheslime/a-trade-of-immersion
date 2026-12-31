package dev.yucktheslime.tradeofimmersion.integration;

import dev.architectury.platform.Platform;
import dev.yucktheslime.tradeofimmersion.config.ToiConfig;
import dev.yucktheslime.tradeofimmersion.entity.CompanionEntity;
import dev.yucktheslime.tradeofimmersion.memory.NpcMemoryStore;
import dev.yucktheslime.tradeofimmersion.security.SensitiveData;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import java.util.*;

/**
 * Optional trusted server-mod API v1. No client packet, command, reflection probe, join event or
 * per-tick scan can fabricate a successful mutation. A source adapter calls capture BEFORE an
 * authoritative operation and publish AFTER that operation succeeds, with its actual race/name/form.
 * No Kagrenac world event is emitted: the record lives only with each legitimate witness.
 */
public final class ModWorldIntegration {
    public static final int API_VERSION = 1;
    public static final int MAX_WITNESSES = 6, MAX_INSPECTED = 18, MAX_SNAPSHOT_TICKS = 1;
    private static final Set<String> REGISTERED = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private ModWorldIntegration() {}

    private static boolean allowed(String source) {
        var cfg = ToiConfig.get();
        return cfg.enabled && cfg.villagerLocalAwareness && cfg.modIntegrationEnabled
                && IntegrationObservation.sourceId(source)
                && cfg.modIntegrationSources != null && cfg.modIntegrationSources.contains(source)
                && Platform.isModLoaded(source);
    }

    /** Producer explicitly negotiates this API once; no behavior changes merely because a mod is present. */
    public static boolean registerSource(String source, int apiVersion) {
        if (apiVersion != API_VERSION || !allowed(source)) return false;
        REGISTERED.add(source);
        return true;
    }

    public static boolean enabled(String source) {
        return allowed(source) && REGISTERED.contains(source);
    }

    public static boolean active() {
        var cfg = ToiConfig.get();
        return cfg.modIntegrationSources != null && cfg.modIntegrationSources.stream().anyMatch(ModWorldIntegration::enabled);
    }

    /** Non-serializable, one-use ticket held by the trusted producer across a committed mutation. */
    public static final class Before {
        private final UUID eventId = UUID.randomUUID();
        private final String source, name, race;
        private final IntegrationObservation.Form form;
        private final boolean monster;
        private final LivingEntity subject, actor;
        private final UUID subjectId, actorId;
        private final ServerLevel level;
        private final long tick;
        private final double radius;
        private final List<LivingEntity> witnesses;
        private boolean consumed;
        private Before(String source, LivingEntity subject, LivingEntity actor, ServerLevel level,
                       String name, String race, IntegrationObservation.Form form, boolean monster, double radius) {
            this.source = source; this.subject = subject; this.actor = actor; this.level = level; this.name = name;
            this.subjectId = subject.getUUID(); this.actorId = actor == null ? null : actor.getUUID();
            this.race = race; this.form = form; this.monster = monster; this.tick = level.getGameTime(); this.radius = radius;
            this.witnesses = beforeWitnesses(level, subject, actor, radius);
        }
    }

    private static ServerLevel logicalServer(LivingEntity entity) {
        if (entity == null || !entity.isAlive() || !(entity.level() instanceof ServerLevel level)
                || !level.getServer().isSameThread()) return null;
        return level;
    }
    private static boolean safeState(String name, String race, IntegrationObservation.Form form) {
        return IntegrationObservation.name(name) && IntegrationObservation.raceId(race) && form != null
                && !SensitiveData.contains(name) && !SensitiveData.contains(race);
    }

    /** Return empty if disabled, on the client, or a malformed/sensitive canonical field. */
    public static Optional<Before> capture(String source, LivingEntity subject, LivingEntity actor, String canonicalName,
                                           String raceId, IntegrationObservation.Form form, boolean fantasyMonsterOrigin) {
        ServerLevel level = logicalServer(subject);
        if (level == null || !enabled(source) || !safeState(canonicalName, raceId, form)) return Optional.empty();
        double radius = ToiConfig.get().eventAwarenessRadius;
        if (!Double.isFinite(radius)) radius = 16;
        radius = Math.max(1, Math.min(16, radius));
        if (actor != null && (logicalServer(actor) != level || actor == subject || actor.distanceToSqr(subject) > radius * radius))
            return Optional.empty();
        return Optional.of(new Before(source, subject, actor, level, canonicalName, raceId, form, fantasyMonsterOrigin, radius));
    }

    /**
     * Return the number of observer records actually added. A failed/cancelled operation must
     * discard its ticket. Subject identity must survive the operation; a replacement with a new
     * UUID is not evidence of evolution. For magical naming, actor MUST be the actual naming
     * server player; do not substitute a guessed owner. For behavior events actor is the affected
     * entity and the state must be unchanged. Other transition types may have no known actor.
     */
    public static int publish(Before before, IntegrationObservation.Kind kind, LivingEntity after, LivingEntity actor,
                              String canonicalName, String raceId, IntegrationObservation.Form form) {
        ServerLevel level = logicalServer(after);
        if (level == null || before == null || before.consumed || level != before.level || !enabled(before.source)
                || before.subject != after || !before.subjectId.equals(after.getUUID()) || before.actor != actor
                || (actor != null && !actor.getUUID().equals(before.actorId)) || level.getGameTime() - before.tick < 0
                || level.getGameTime() - before.tick > MAX_SNAPSHOT_TICKS) return 0;
        before.consumed = true;
        if (!safeState(canonicalName, raceId, form) || kind == null
                || (kind == IntegrationObservation.Kind.NAMED && !(actor instanceof ServerPlayer))) return 0;
        if (actor != null && (logicalServer(actor) != level || actor == after
                || actor.distanceToSqr(after) > before.radius * before.radius)) return 0;
        String actorName = actor == null ? "" : actor instanceof ServerPlayer p
                ? p.getGameProfile().getName() : actor.getName().getString();
        var observation = new IntegrationObservation(before.eventId, System.currentTimeMillis(), before.source, kind,
                after.getUUID(), before.name, before.race, before.form, canonicalName, raceId, form,
                before.monster, actor == null ? null : actor.getUUID(), actorName);
        if (!observation.valid(SensitiveData::contains)) return 0;
        return recordWitnesses(before, observation);
    }

    private static boolean isNpc(LivingEntity e) {
        return e instanceof VillagerEntityMCA || e instanceof CompanionEntity;
    }
    private static boolean awake(LivingEntity e) {
        return e.isAlive() && !e.isSleeping();
    }

    private static List<LivingEntity> beforeWitnesses(ServerLevel level, LivingEntity subject, LivingEntity actor, double radius) {
        final double rangeSq = radius * radius;
        var witnesses = new ArrayList<LivingEntity>(MAX_INSPECTED + 2);
        if (isNpc(subject) && awake(subject)) witnesses.add(subject);
        if (actor != null && isNpc(actor) && awake(actor)) witnesses.add(actor);
        List<LivingEntity> nearby = new ArrayList<>(level.getEntitiesOfClass(LivingEntity.class,
                subject.getBoundingBox().inflate(radius), e -> isNpc(e) && awake(e) && e != subject && e != actor
                        && e.distanceToSqr(subject) <= rangeSq));
        nearby.sort(Comparator.comparingDouble(subject::distanceToSqr));
        int inspected = 0;
        for (LivingEntity observer : nearby) {
            if (inspected++ >= MAX_INSPECTED) break;
            if (canSee(observer, subject, actor, rangeSq)) witnesses.add(observer);
        }
        return List.copyOf(witnesses);
    }

    private static boolean canSee(LivingEntity witness, LivingEntity subject, LivingEntity actor, double rangeSq) {
        return witness.distanceToSqr(subject) <= rangeSq && witness.hasLineOfSight(subject)
                && (actor == null || (witness.distanceToSqr(actor) <= rangeSq && witness.hasLineOfSight(actor)));
    }

    private static int recordWitnesses(Before before, IntegrationObservation observation) {
        int count = 0;
        var memory = NpcMemoryStore.get();
        // Require presence both before and after a single committed mutation; never credit a newcomer.
        for (LivingEntity witness : before.witnesses) {
            if (count >= MAX_WITNESSES) break;
            if (logicalServer(witness) != before.level || !awake(witness)) continue;
            boolean experienced = witness == before.subject || witness == before.actor;
            if (!experienced && !canSee(witness, before.subject, before.actor, before.radius * before.radius)) continue;
            if (memory.integration(witness.getUUID(), observation, experienced)) count++;
        }
        return count;
    }
}
