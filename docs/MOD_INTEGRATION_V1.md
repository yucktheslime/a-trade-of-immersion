# Witnessed mod integration API v1

**Implementation status:** TOI's server-side receiver, persistent per-NPC records, attitude policy and normal conversation-context path. No changes to Hearthwright itself. Native Tensura magical-naming/evolution callbacks are not claimed to work until their source owner connects the authoritative success path. The producer must be installed in the Minecraft server, not in Kagrenac. No extra PHP plugin, backend endpoint, embedding request, model turn, client packet, or per-tick poll is needed.

## Contract

Use `dev.yucktheslime.tradeofimmersion.integration.ModWorldIntegration` (Java 21, Minecraft server thread). Producer add-ons may depend on the new TOI API at compile time, or soft-link it with a dedicated optional class loaded only when TOI is present. Absence of TOI, a failed handshake or disabled source must **not** affect the underlying gameplay. No commands or synthetic name tags are accepted as magical-naming evidence.

```java
int ModWorldIntegration.API_VERSION; // 1
boolean ModWorldIntegration.registerSource(String source, int apiVersion)
boolean ModWorldIntegration.enabled(String source)
Optional<ModWorldIntegration.Before> ModWorldIntegration.capture(
    String source, LivingEntity subject, LivingEntity actor, String canonicalName, String raceId,
    IntegrationObservation.Form form, boolean fantasyMonsterOrigin)
int ModWorldIntegration.publish(
    ModWorldIntegration.Before ticket, IntegrationObservation.Kind kind,
    LivingEntity after, LivingEntity actor, String canonicalName, String raceId,
    IntegrationObservation.Form form)
```

Source must be an actually installed and explicitly allowed mod ID. Default `modIntegrationEnabled=true` and `modIntegrationSources=["tensura_hearthwright"]`; `enabled` also respects TOI's master switch and `villagerLocalAwareness`. A producer must negotiate a matching version explicitly; just installing Hearthwright does not activate the behavior. The handshake is a server-mod trust/capability boundary, not a sandbox against malicious Java mods. Only server-trusted mods should be installed.

At an actual successful mutation:

1. Read the canonical old race/name/form and monster lineage from the owning mod, **before** modifying it. Capture a ticket with the actual actor (or null when genuinely unknown). Do not guess the previous race from a current skin, or the namer from ownership.
2. Perform the existing validated operation unchanged.
3. On success, read actual final canonical values and publish exactly once. Discard the ticket on failure/cancellation/no-op. Naming requires the actual `ServerPlayer` responsible. Evolution/transform may pass a null actor when truly unknown. For named transformations publish distinct event types only if both real events occurred. A transition must preserve the same living object and UUID; an entity replacement is not proof of continuity.
4. Tickets expire after one game tick (capture at mutation commit, never at animation start), must remain in the same logical server level, and can be consumed only once. Names consist of letters, numbers, spaces, underscores and limited name punctuation (40 chars), race IDs are bounded namespaced identifiers, control/markup/sensitive strings are rejected. Never include credentials or arbitrary player chat in canonical fields.

`Kind.NAMED` requires a changed name and real naming player; `EVOLVED` changed race; `TRANSFORMED` changed actual form (BEAST/HUMANOID/OTHER). No-op changes do not produce records. Optional `HELPED` / `ATTACKED` kinds require an actually completed beneficial/hostile encounter, known fantasy-monster origin, an actual affected living entity, and unchanged identity state; no reputation inference from race alone. Only these verified encounters adjust the stable per-NPC monster attitude. Baseline is a UUID-seeded three-way choice (wary, neutral, welcoming); score is bounded to −4…+4 and retained in the same NPC memory file, with no universal prejudice. The trait concerns **fictional game monsters only**, not humans or real-world demographic groups.

## Witnessing and receiving

At most six actual NPCs (MCA villagers or TOI companions), inspecting at most 18 nearest candidates per event, within a maximum 16-block radius. Participants experience their own event; others must be awake at both capture and publish and have line of sight to the subject and any known actor, who must also be within range. Witnessing is independent of LLM active-slot availability; no model work happens then.

The typed record includes subject/actor UUID, prior/current fields, origin, source, event ID and time, persisted only in each observing NPC's normal world memory. No global `event.php` feed. Cap: 48 records, same event ID or same observation within two seconds deduplicated. Actual participant/witness distinction is preserved. Existing text memories remain untouched. Only relevant facts belonging to the current NPC are included in its ordinary new AI turn, as data, with no UUID in the prose. No world scan on ticks. Existing local overhearing can spread what NPCs actually say nearby. Once the first real witness record is accepted, a tiny persistent world marker changes ordinary villager speech logging from session-global to speaker-scoped (same rate limit, still visible in authorized dashboard logs); its existing local listeners continue to hear it. This preserves ordinary speech logging and prevents a later natural-language paraphrase, even after a restart or the producer is disabled, from silently becoming global NPC knowledge. Worlds without actual integration observations retain existing behavior. If the scope marker cannot be saved, the first integration record is rejected.

Kagrenac already supports bounded per-NPC turn context; the bridge uses the `integration_memory` field within its existing maximum ten keys/200 chars. The local OpenAI-compatible prompt includes up to four selected observations. A normal turn can be logged or saved by configured Kagrenac memory systems and visible to authorized server operators/trusted plugins. Do not use this as a confidential messenger. No separate automatically global fact promotion or gossip is introduced by this API.

## Hearthwright owner handoff (inspected public source commit 442c646)

- [TensuraSocialCallbackBridge.java](https://github.com/yucktheslime/tensura-hearthwright/blob/442c646/src/main/java/dev/yucktheslime/tensurahearthwright/modules/social/TensuraSocialCallbackBridge.java#L64-L85) currently has reflection-only optional naming/evolution listeners. Naming extracts entity and name, but **not** who named it; evolution extracts current humanoid state, **not** the before race. The event class lists and binding do not establish post-success semantics. Do not insert a guessed call there. Verify installed Tensura's actual event API and success phase, capture real pre-state/actor at the mutation path, then publish after confirmed success. Existing [HumanoidSocialGate.java](https://github.com/yucktheslime/tensura-hearthwright/blob/442c646/src/main/java/dev/yucktheslime/tensurahearthwright/modules/social/HumanoidSocialGate.java#L150-L167) already documents post-success naming/evolution/form evidence callbacks; the source owner can extend the validated call sites to publish, not change the social gate.
- [DragonHumanizationService.requestForm](https://github.com/yucktheslime/tensura-hearthwright/blob/442c646/src/main/java/dev/yucktheslime/tensurahearthwright/modules/dragon/DragonHumanizationService.java#L141-L152) has an explicit validated `ServerPlayer actor`, and delegates to `DragonFormAdapter.transitionEntity`. Capture just before the validated transition; after confirmed actual form change, publish TRANSFORMED using the same entity and verified current identity/form. Do not publish on the projection attempt or on rejected/no-change results. `afterFormCommit` is a post-commit callback but lacks the actor and old form, so it cannot alone provide those facts.
- The first standalone adapter can compile against this API and call it in an optional Hearthwright integration class. If the source owner does not expose these confirmed callbacks yet, deploy only the receiver; no magical naming/transform events will be generated automatically. Future Ice and Fire, Tensura and other pack integrations should obtain canonical fields from their owning mod; add the actual producer mod ID to the operator allowlist and negotiate v1. Never scrape NBT each tick or report changes only because a nearby entity looks different.

Pseudo-call after successful naming, to illustrate placement (not a claim of Tensura method names):

```java
// Inside the confirmed naming operation's producer adapter:
if (ModWorldIntegration.registerSource("tensura_hearthwright", 1)) {
    var before = ModWorldIntegration.capture("tensura_hearthwright", target, actualNamingServerPlayer,
        actualOldName, actualOldRaceId, actualOldForm, verifiedMonsterOrigin);
    // The existing code performs the real mutation. This block runs AFTER it succeeds.
    if (verifiedSuccessfulMutation) before.ifPresent(t ->
        ModWorldIntegration.publish(t, IntegrationObservation.Kind.NAMED, target,
            actualNamingServerPlayer, actualNewName, actualNewRaceId, actualNewForm));
}
```
