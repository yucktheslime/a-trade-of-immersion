# Trade of Immersion — MCA living-world roadmap

**Scope:** TOI remains an AI and world-awareness extension for existing MCA Reborn characters. MCA owns family, hearts, profession, personality, movement, inventory and identity. Tensura/Hearthwright and other gameplay mods retain their own skills, world state, quests, permissions and rewards. Do not replace entities or introduce another competing AI/relationship engine. Custom body rendering and physics should ship in a separate optional mod, preserving existing saved data.

## Reference patterns

- [MCA AI Expansion](https://github.com/Ha-TheNut/mca-ai-expansion): standing orders, commitments, meaningful refusals and actions with family/mood context.
- [VillAIgence](https://github.com/True-Ruslan/villAIgence/blob/1.21.1/docs/PROJECT_STATE.md): persistent factual observations versus reports, bounded recall and NPC rumor propagation. It is an MCA-derived replacement, **not** a companion dependency.
- [AI Pal](https://modrinth.com/mod/ai-pal): small, deterministic task engine with occasional model decisions; not a NeoForge dependency.
- [Mercenary Horn](https://www.curseforge.com/minecraft/mc-mods/mercenary-horn/files/10152907): ambient banter, morale and distinction between environmental stress and mistreatment.
- [CHIM Oghma](https://dwemerdynamics.com/chim/oghma/): character-scoped lore, witness provenance, faction/local rumor spread, current-save facts.
- [CHIM Background Life](https://dwemerdynamics.com/chim/living-world/): cautious separation of observing existing schedules from driving AI actions.
- [RimTalk](https://github.com/jlibrary/RimTalk/blob/main/README.md): snapshot on game thread, asynchronous dialogue requests, apply results on game thread, priority queue, bounded memory.

These are architectural comparisons, not dependencies or claims of compatibility.

## Delivery order

1. **Grounded recall (first slice):** cheap relevance ranking plus recent events, per-NPC file, capped queries, actual MCA local scene and witnessed danger. No added model requests or new gameplay mutations. Test old relevant facts, duplicate noise, memory eviction/reload and real witnesses with occlusion and multiplayer controls.
2. **Local social initiative:** event-driven remarks and bounded off-duty conversations between nearby NPCs; respect native schedules, sleep, combat, friendship and permissions. No idle LLM loops. Budget per-player and per-world; direct player chat takes precedence. Persist conversation results, don't globally leak private knowledge.
3. **Commitments and goals:** explicit task receipts and persistent due dates tied to actual MCA jobs/PlayerEngine or incumbent quest systems; the AI may propose but only validated tools can change state. A promise isn't proof of completion.
4. **World continuity:** deterministic summary of actual events during absence, rumor provenance and local/faction scoping, death and family changes; no invented history. Existing Kagrenac advanced memory continues to work; optional backend enhancement must preserve protocol caps and offline behavior.
5. **Expressive delivery:** use existing MCA look, animations and speech events to fit personality/context; no extra rendering systems in TOI. Standalone body add-on can opt into other body mod rendering when available.

## Performance gates

- Native Minecraft actions, events and schedules remain authoritative and functional offline.
- No global every-tick entity scan or model generation. Bounded nearby witnesses and turn-only retrieval; long-lived records saved atomically, released through existing LRU.
- Reuse existing active-NPC cap, proximity culling and request queue. Check server tick times, memory use, model calls and queue pressure with single-player and dedicated multiplayer at low/high NPC populations. Distinguish pure tests, actual native tests, and a real full-pack playtest.
- No paid service required; no automatic provider switch or background generation charged to players. No live save modification during development.

### Voice handoff (follow-up)
- TOI reserves a single exact line for a particular NPC UUID, rather than suppressing all MCA speech for that NPC for fifteen seconds. A failed or timed-out synthesis releases that line to MCA; a newer reserved line cancels an outdated queued clip. No additional TTS requests are introduced.
- The existing Kagrenac per-NPC profile and explicit voice/pitch override stay intact. New automatic profiles use configured sex-specific pools (or name-classified / known stock voices), avoid assigning unknown-sex speakers to sexed NPCs, and get a subtle stable pitch offset. A finite pool can be reused; this is not a promise of unlimited distinct voices.
- Keep the existing voice library intact; curate the configured pools without deleting user samples. No live backend deployment in this candidate.
- Remaining: MCA's personalized translated phrase IDs are resolved on the client, not a dedicated server. Let native speech handle unresolved lines for now rather than reading keys or speaking private targeted dialogue to everyone nearby. A future integration should use the exact client-resolved text, with server-issued authorization, rate limits and per-line correlation. Test actual client audio and fallback behavior; server smoke alone is not client TTS approval.

### Conversation loops and turn freshness
- The latest accepted direct or group player input invalidates obsolete response work, even when the new turn is waiting on the AI budget. Older asynchronous replies must not speak or run actions. Obsolete queued turns skip the backend request.
- Compare against up to six recent utterances for that actual speaker/partner. Catch older A–B–A echoes without consuming an extra retry; retain the existing bounded immediate-repeat retry and allow brief natural responses like yes/no.
- Prompt instructions prioritize the latest topic and a concise clarification over resurrecting an old topic. This applies both locally and in the included Kagrenac server.
- Existing per-NPC cooldown remains; not every rapidly typed message is accepted. Kagrenac's historical database is NPC/world scoped; no new cross-player repeat lookup or schema migration. Local regression tests and native build precede client conversational testing.

### Local initiative: first deterministic slice
- A nearby MCA villager can greet a player entering a populated area. It checks MCA hearts, mood-compatible personality and local time, without replacing any native schedules. A witness to a genuine attack may make a short caution/concern remark to a visible player.
- One local player sample every ten seconds for the entire server; at most eight greeting candidates or the existing six event witnesses. Per-player, per-NPC and overall cooldowns, a five-minute greeting cooldown, and a quiet period after player input. No greeting during queued or running AI work. Skip resting, working, fighting, panicking and hostile NPCs.
- Ambient text uses a separate dialogue kind; it does not change the last direct conversation target, call another model or voice provider, or modify hearts/AI schedules. Records the actual delivered line only in its recipient's conversation.
- Config: villagerAmbientInitiative (default true). Turn off independently of witnessed-memory awareness. Requires native client validation for actual appearance and responsiveness.

### Sensitive information safeguards (default on)
- Block recognized credentials, actual configured tokens, common payment-card patterns (Luhn check), email addresses, SSNs and formatted phone numbers before TOI direct dialogue echo, routing, memory, model or TTS. Recognized public-chat secrets are cancelled by default through the chat event (blockSensitivePublicChat=false restores ordinary chat broadcast, but TOI still rejects secrets). Earlier logging/listeners, other mods and client history are outside this guarantee. Speech recognition necessarily receives audio before text filtering; don't speak private information into an external STT service.
- Scrub new memory strings, existing text sent to model/embedding providers, generated replies and TTS; drop model-requested actions that contain recognized sensitive strings. Never log raw provider error bodies. This is best-effort pattern filtering, not a universal personal-information detector and not retroactive deletion of existing saved records.
- Public model/speech endpoints require HTTPS. Loopback and private address LAN services remain supported; if a trusted local Docker/mDNS hostname needs HTTP, an operator must explicitly enumerate it in TOI_TRUSTED_HTTP_HOSTS in the applicable Minecraft / backend process environment. Never whitelist public insecure hosts. Do not embed credentials in URLs. API keys remain server-side; use environment variables TOI_API_KEY, TOI_KAGRENAC_TOKEN and TOI_STT_API_KEY rather than copying configuration files across machines. The TOI JSON config is written atomically with owner-only POSIX permissions where supported; Windows uses existing ACL inheritance.
- Ordinary deliberately audible roleplay messages still follow existing group dialogue and overhearing rules. This is not a private messenger. Full player-scoped remote conversation privacy requires a separate design for history and voice routing; do not treat NPC chat as a confidential channel. Non-operators no longer get global companion locations, full voice library, or detailed remote service diagnostics by default. Server operators may explicitly expose voice sample choices with voiceLibraryForEveryone, but full NPC voice-list diagnostics remain operator-only.
- A copied world preserves NPC UUIDs. Before any real-client speech tests verify a disposable Kagrenac endpoint, separate PostgreSQL database and fresh dialogue session. A different dialogue session alone does not isolate voice profile IDs. If not available, mock/offline with live speech disabled.

- The Kagrenac dashboard defaults to loopback-only even with no forwarding headers. Explicit proxied dashboard use needs an exact dashboard_trusted_proxies peer and external authentication; proxy headers alone are never proof of authentication. Public game API continues to require its bearer token.
