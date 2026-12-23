# Changelog

## 0.6.5

- Bedrock villager scene loader: drop-in packs in config/tradeofimmersion/packs/, /toi scene commands, Bedrock-to-Java root and limb alignment, per-scene offsets, adult-only gating.

## 0.6.4 (2026-12-01): NPCs stop giving the same answer whatever you say (server 0.3.9-toi)
- **The bug.** With Kagrenac, every villager reply was logged as a `villager_spoke` world event for *no NPC in
  particular*, and the server put up to 6 such events from the last 30 minutes into **every** NPC's prompt as
  "recent events", the speaking villager's own prompt included. That villager's last lines were then in its prompt
  twice or more (once in its chat history, again as recent events), and roleplay models (Venice) parroted them, so the
  NPC answered the same thing whatever you typed. 0.6.3's group conversations added more such lines. For
  OpenAI-compatible backends the player's line was also saved before the history was read, so it was in the prompt
  twice (in "Earlier conversation" and again as the current line).
- **Spoken lines are scoped (server).** `turn.php` now leaves out an NPC's own spoken lines (new event context
  `speaker_id`, or a `villager_spoke` text starting with the NPC's own name for older games and older rows), drops
  events that only repeat a line already in that NPC's history, drops duplicate events, and keeps at most
  `recent_spoken_events_limit` (default 3) other speakers' lines among the `recent_events_limit` (6) events.
  The game sends `speaker_id` with every villager line and villager action result. Against an older server (no
  `spoken_event_scoping` capability) the game no longer sends villager lines as events at all, so this jar alone
  already stops the echo; nearby villagers still overhear lines locally.
- **The player's line is the latest turn.** Villager prompts read the history before saving the new line, so it is
  in the prompt once, as the last thing, marked "Now <player> says to you: ... Answer that". Overheard lines are
  deduped against the history and never include the villager's own lines. A companion's prompt leaves the player's
  current line out of "Recent conversation" (it was saved before the prompt was built) and shows it once under "Now".
  The server's system prompt now says to answer the latest message and never repeat an earlier reply, and honours
  the game's `reply_max_words` context (TOI sends `villagerReplyMaxWords`, 30) so TOI's word limit reaches the model.
  Villager turns also send a short `persona` (the MCA profile line).
- **Repeat guard.** A reply that is the same or nearly the same as that NPC's last reply (normalized: case,
  punctuation and spacing ignored; or 80% containment or word overlap) is asked for **once** more with a note
  ("your last reply was ...; do not repeat yourself, respond to what was just said"); the note is for that call only.
  The Kagrenac server does this itself (capability `repeat_guard`, config `repeat_guard`, default true, never in mock
  mode); the game retries only when the server did not, and only through the AI budget, the per-minute AI cap and the
  LLM queue. A reply that still repeats is not spoken (its actions still run) and the dialogue box says so. Never more
  than one retry per line. A villager answering a companion that repeats itself ends that conversation instead, and a
  group-conversation joiner that repeats its own last line or the answer it reacts to stays quiet.
- Server 0.3.9-toi: new `lib/repeat_guard.php`; changed `lib/events.php`, `lib/turn.php`, `lib/llm.php`,
  `lib/app.php` (capabilities), `lib/version.php`; `config.example.php` documents the two new settings (both optional).
- Tests: `RepeatGuardTest` (similarity, retry once then drop, bounded loop, nudge, overheard dedupe, the companion's
  current line shown once), `ConversationMemoryStore.lastLine`, and `kagrenac-server/tests/repeat_guard_test.php`
  (event scoping by speaker id and by name, history dedupe, duplicate events, spoken cap, total limit), run in CI.

## 0.6.3 (2026-11-29): group conversations, and MCA villagers act on what they say
- **Group conversations.** When an NPC answers a player (dialogue box, push-to-talk, or addressed public chat, also
  a conversation that continues), MCA villagers standing nearby who heard it may join in with one line of their own.
  The joiner goes through the same villager AI as a direct answer: its MCA profile (personality, mood, hearts with
  the player), its conversation memory, MCA's villager chat (so MCA's realtime/online TTS speaks it, and the line
  shows in the dialogue box) and TOI voice when `voiceEnabled` is on. Its prompt says who is present, what was just
  said and what it overheard recently, and it may stay out of it by answering `(silent)`. Your own companions nearby
  can join too, through a normal AI turn (`groupJoinCompanions`).
- **Bounded.** One roll per answered line (`groupJoinChance` 0.35), at most `groupJoinMaxPerLine` (1) joiners, a gap
  per conversation after anyone joined (`groupJoinGapSeconds` 12), a cooldown per NPC (`groupJoinNpcCooldownSeconds`
  45), `groupJoinRadius` (8 blocks from the player or the addressed NPC, within hearing range), and only villagers
  that can talk, are awake, are inside the AI budget, are not already thinking, while the LLM queue has no backlog
  and the per-minute AI cap has room. A bystander the line or the answer names skips the chance roll (not the caps).
  A joiner's line never starts another join. `ChatRouter`'s rules for who is addressed are unchanged.
- **Villagers overhear.** MCA villagers within `chatHearingRadius` now remember what they overhear (player lines,
  NPC answers, other joiners), like companions already did (`villagerOverhear`). It is kept in their conversation log
  under its own key, at most 20 lines, so it never reads as something said to them; a villager you then talk to gets
  the last few overheard lines in its prompt (Kagrenac: an `overheard` context entry).
- **MCA villager actions.** A villager's AI answer to a player may now act, and every action runs through MCA
  Reborn's own interaction handler (`VillagerCommandHandler#handle`, the same command MCA's Interact screen sends),
  not a separate TOI system: `follow`, `stay`, `wander` (MCA move), `go_home`, `ride_along` / `stop_riding`
  (MCA ridehorse), `work` (harvesting, chopping, hunting or fishing) and `stop_working`. Chores need a family
  (not a baby) or hired villager, like MCA's Work menu. Trade, inventory, gifts, divorce, procreate, adopt, hire,
  execute/pardon, slap, sethome/setworkplace and the like are never offered, even if a config lists them. Replies are
  validated like companion actions (allowlist `villagerAllowedActions`, `villagerMaxActionsPerReply` 2, no repeats,
  one movement action per reply); refusals show in the dialogue box, what the villager did is noted in its log and
  sent to Kagrenac (`action_result`, and `result.php` for Kagrenac turns). Companions keep `ActionExecutor`.
- **Kagrenac.** Villager turns now send `offered_actions`, reusing `follow_player`, `hold_position`, `mount`,
  `dismount`, `farm`, `chop` and `stop_job` (already in the shipped server allowlist, so no server change is needed
  for those) plus new catalog names `wander`, `go_home` and `mca_chore` (add them to the server's `allowed_actions`;
  `config.example.php` lists them). A plain Kagrenac template only gets follow and stay. OpenAI-compatible backends get
  the action list and answer in JSON; the mock understands "follow me", "wait here", "you can go" and "go home".
- Tests: `McaActions` (MCA command mapping, aliases, forbidden commands, allowlist, plan validation and caps,
  Kagrenac protocol mapping), `GroupJoinPolicy` (chance, eligibility, mentions, caps, cooldowns, gap, queue backlog,
  distance weighting, silence), Kagrenac villager reply validation, and overheard memory.

## 0.6.2 (2026-11-27): each female NPC gets one bust model, TOI's or mcabp's, and both jiggle
- **One bust model per female NPC.** The first time a female NPC is seen (a new spawn, or an existing NPC the first
  time it loads) it is rolled once between **`toi`** (this mod's Body Shapes bust and its own jiggle) and **`mcabp`**
  (MCA: Female Gender Physics' bust and physics). The choice is saved with the NPC, synced to clients and kept across
  reloads (`mcabodyshapes:bust_model`). Exactly one bust is ever drawn. This covers MCA villagers and explicitly
  female adult companions; players always use the TOI bust. The seat, hips, thighs and every other slider stay TOI's
  for both, and **the TOI seat jiggle runs for every NPC whichever bust it rolled**.
- **toi:** unchanged from 0.6.1: TOI's mesh and `BodyPhysics` jiggle, breast gene 0 so mcabp draws nothing.
- **mcabp:** TOI's bust mesh is hidden for that NPC and MCA's breast gene carries Bust Size (slider 0-2 mapped onto
  the 0-1 gene), so mcabp draws and jiggles it. mcabp already ticks MCA villagers; for TOI companions it is driven
  through their client-side MCA record, whose Breast gene now follows the model (an explicit `/toi body breast` edit
  still wins). A client without mcabp, or with mcabp's `renderingEnabled` off, shows the TOI bust instead; with mcabp
  not installed everyone gets the toi look.
- **Config** (`config/mcabodyshapes-common.toml`, read by the server): `boobs` = `random` (default), `toi` or `mcabp`
  (a forced value applies to everyone, replacing the stored choice) and `boobsMcabpChance` (0 to 1, default 0.5) for
  the random roll.
- **Commands:** `/mcabody boobs <target> toi|mcabp|reroll` (op; villagers and companions) and `/mcabody get` now ends
  with `boobs <model>`. `/mcabody physics` (client) also shows the looked-at NPC's bust model, which jiggles run
  (TOI bust, TOI seat), and what mcabp itself holds for it (supported, gender, bust size, live physics offset).
- Removed 0.6.1's coupling of the TOI bust to mcabp's bounce multiplier and master toggle: with the per-entity choice
  an NPC on the toi model jiggles by this mod's own `[physics]` config only.
- Tests: `BustModelRules` (roll, chance, forcing, stored choice kept, client resolution, gene mapping) and
  `PhysicsRules` (the toi bust jiggle and the seat jiggle stay on for every model, config still switches each off).
  Tried on a dedicated NeoForge server: female villagers roll toi/mcabp, toi writes gene 0, mcabp writes the bust
  gene, males are untouched, and the value is saved in the entity data.

## 0.6.1 (2026-11-27): Bust physics works when MCA Female Gender Physics is installed
- **Bust jiggle with mcabp.** 0.6.0 left the bust to MCA: Female Gender Physics when that mod (`mcabp`)
  was loaded, but this mod also writes MCA's breast gene to 0 in that case (so the two bust meshes do
  not stack). The result was no bust physics at all: mcabp had nothing to jiggle, and the TOI
  `BustRenderer` stayed static. 0.6.1 always drives the jiggle on TOI's own bust mesh. The breast gene
  stays at 0 when mcabp is loaded, so there is still no double bust. If mcabp's bounce multiplier and
  master physics toggle can be read they are honored; a missing or failed reflection never disables
  TOI physics.
- **Motion sampling.** Vertical speed and turn are sampled from the last stepped pose, not only from
  `entity.yo`, so interpolated MCA villagers, TOI companions and other players are not stuck at a
  zero velocity. Bust and seat share one sample per tick. Config defaults (`bodyPhysics` true,
  intensities 1.0) and client-config registration are unchanged; both renderers already called
  `BodyPhysics`.
- **Status.** A one-time client log line reports the gate, and `/mcabody physics` (client command)
  prints the same plus the looked-at figure or yourself (eligible, bust and seat size).
- Unit tests cover `JiggleSpring` walk bob, mcabp gating (including a failed-reflection default)
  and motion sampling.


## 0.6.0 (2026-11-27): Bust and seat physics for body shapes
- **Bust and seat jiggle (NeoForge, MCA Body Shapes).** The body-shape bust and seat meshes now have their own
  spring-damper physics, built for this mesh rather than borrowed from MCA: Female Gender Physics. It is client-side
  and per entity, with a separate spring for the bust and the seat. It reacts to vertical movement (a kick on jumps
  and landings), walk/sprint bob, and body-turn sway, and is interpolated between ticks. Riding, sitting and sleeping
  damp it down. Each frame it is applied only as a small offset and tilt of the existing mesh about its attachment
  line (bust up to 0.6 px, seat up to 0.5 px, plus a few degrees). No size or cap changes: Bust Size 2.0, seat 3.0
  and the 1.95 px bust depth cap are as before.
- Same gate as the shapes: explicitly adult (`BodyShapeAge.isShapeableAdult`) and explicitly female only.
- **Config** (`config/mcabodyshapes-client.toml`, new `[physics]` section): `bodyPhysics` (default true),
  `bustPhysicsIntensity` and `seatPhysicsIntensity` (0 to 2, default 1). The unused 0.5.x `seatPhysicsEnabled` /
  `seatPhysicsIntensity` top-level keys are gone, so their old off / 0 values don't carry over.
- **With MCA: Female Gender Physics (`mcabp`)** the bust is left to that mod exactly as before: no bust jiggle from
  this mod, and the breast gene write is unchanged. The seat still gets this mod's physics.
- Physics state is held per entity in a weak map and dropped when the client level changes. The spring math
  (`JiggleSpring`, common code) has unit tests for settling, bounds, intensity 0 and tick interpolation. The old
  unused `SeatPhysics` / `SeatPhysicsManager` classes were removed. Fabric gets the shared code but still has no
  body shapes.

## 0.5.1 (2026-11-26): Talk (AI) box no longer closes instantly
- **Talk (AI) box.** Clicking **Talk (AI)** (or pressing V) on MCA's interaction screen no longer closes the
  talk field immediately. MCA's `InteractScreen.onClose` tells the server the interaction ended, and the server
  calls `stopInteracting()` → `ServerPlayer.closeContainer()`; the client's `ClientboundContainerClosePacket`
  then runs `LocalPlayer.clientSideCloseContainer()`, which always does `setScreen(null)` and was wiping the
  new box a tick later. The box now opens a couple of ticks after MCA's screen closes, and if something else
  closes it in the first moments without you closing it (Escape or Send), it reopens once. The V key is not
  typed into the field.
- **MCA text-to-speech.** When this mod's voice is on and it is voicing a line (AI replies, and by default
  MCA's own scripted villager lines too), MCA's built-in TTS is not called, so you no longer get "Your game
  language is not supported by the text-to-speech" and you don't hear two voices. `mcaLinesUseToiVoice`
  (default true) sends MCA's scripted lines through Kagrenac PocketTTS with the same per-NPC voice. Turn it
  off to leave those scripted lines to MCA's TTS. If this mod's voice is off or cannot play, MCA's TTS is
  used as before.


## 0.5.0 (2026-11-26): MCA Body Shapes bundled (NeoForge), shapes for adult female companions
- **MCA Body Shapes 0.6.2 is now part of the NeoForge jar** (by yucktheslime, MIT, previously a separate
  private mod). It ships as a second mod in the same jar with its original mod id `mcabodyshapes`
  (version 0.7.0-SNAPSHOT), so saved `mcabodyshapes:body_shape` / `body_shape_assigned` data on villagers and
  players and `config/mcabodyshapes-common.toml` / `-client.toml` keep loading. Remove a separate
  `mca-body-shapes-*.jar` from `mods/` (two copies of the same mod id will not load). Fabric does not get it.
- Body-shape sliders, the Shape tab in MCA's villager editor, `/mcabody`, the clothed seat/bust/thigh meshes and
  the adult-only rule (`BodyShapeAge.isShapeableAdult`) and size caps are unchanged.
- **One pregnancy, one belly.** The Body Shapes belly mesh (three phases) now follows this mod's pregnancy phases
  instead of MCA's `HasBaby` / `BabyAge` (which TOI pauses). The server syncs the raw pregnancy progress next to the
  belly size. TOI's own simple belly (body scale and breast shift) steps aside on MCA models wherever Body Shapes
  draws the belly (adult MCA villagers and players), and is still used for companions, vanilla-model players and on
  Fabric. `bellyVisual` in `tradeofimmersion-life.json` turns both off.
- The Shape tab's pregnancy slider and `/mcabody pregnancy <target> <0..1>` now set a TOI pregnancy: they start one
  (with the villager's MCA partner, if any), move it to that progress, or end it quietly at 0. Needs
  `pregnancyPhases` on. 100% is kept just short of birth.
- The Shape tab is hidden when MCA's editor is open on a TOI companion (shapes cannot be saved on companions).
- The Body Shapes belly mesh uses thirds of pregnancy progress and only lines up with the default `pregnancyPhaseCount` of 3 (noted in `LifeConfig` and the `maxBellyDepth` config comment).
- **Companion body shapes (NeoForge).** An A Trade of Immersion companion is shaped only when it is
  explicitly female *and* explicitly adult. Gender comes from the companion or its saved body data,
  with no fallback to `companionGender` and no default of male. Age is the saved `ageState` (written
  as `adult` when a look is first generated). If either is unset or unrecognized, the companion stays
  unshaped. The Shape tab follows the same rule.
- Body Shapes' dev screenshot runner (`devshot`) is not part of the repo and is excluded from every jar.

## 0.4.0 (2026-11-25): Phases 1-4: chat filter, MCA life/marriage/pregnancy, jobs/mounts/item learning, AI budget
- **Chat filter / routing.** Public chat only starts an AI turn when a player addresses an NPC: by name
  (whole word, accent-insensitive, nicknames count), a group vocative at the start of the line
  (`everyone`, `everybody`, `guys`, `team`, `all of you`), looking at them (`chatLookDegrees` /
  `chatLookRange`), a recent conversation with that NPC (`chatContinueSeconds`), or the dialogue box.
  Nearby companions still overhear the line as memory. The old "owned companion answers every nearby
  line" behaviour is off by default (`ownerChatWithoutAddress`).
- Public chat can also address MCA villagers by name or look (`aiVillagerPublicChat`). If MCA Reborn's
  own villager ChatAI is on (`enableVillagerChatAI`), a startup warning is logged and those public-chat
  lines are left to MCA (`aiSkipVillagersWhenMcaChatAi`) so both AIs do not answer the same line.
  Dialogue-box talk still uses this mod's AI. MCA's interaction-screen dialogues are unchanged.
- Per-NPC cooldown for chat and dialogue-box turns (`aiNpcChatCooldownSeconds`, default 2s), on top of
  the existing per-companion gap and the global per-minute cap. The public-chat filter can be switched
  off with `chatFilterEnabled`.
- Unit tests for the line filter, name matching and the routing rules.
- **Phase 4 AI budget.** Only NPCs within `aiProximityRange` of a player (default 64 blocks) may use
  the AI (LLM calls and heavy AI ticking). At most `aiMaxActiveNpcs` (default 8) are active at once,
  chosen by: the player is looking at them, a recent conversation or interaction, companion ownership,
  then closer distance. The rest stay in the world and keep ordinary Minecraft AI; their AI turns wait
  until a slot opens. LLM requests themselves are limited to `aiMaxConcurrentRequests` (default 2) in
  flight, with a FIFO queue. NPC memory is saved to disk and dropped from RAM when the NPC unloads,
  goes idle (`aiMemoryIdleSeconds`, default 120) or the LRU cache (`aiMemoryCacheSize`, default 32)
  is full; it reloads on the next access. Other phases should call `AiBudget.isActive(entity)` before
  an AI turn. All keys are 0 to disable that limit. `/npc ai status` shows the budget. Unit tests
  cover the cap, priority, LLM queue and LRU, including a 2000-NPC stress case.
- **Phase 3 jobs, mounts and item learning.** Companions can farm (harvest and replant), chop natural
  trees, mine exposed blocks they can walk to, dig a straight 1x2 tunnel or staircase, bridge a gap
  with blocks from the bag, and fetch items from the ground or a nearby chest. Vanilla pathfinding
  still cannot plan a mine; buried ore is not dug out automatically, and tunnels are straight lines
  that stop at lava, chests or unbreakable blocks. Mounts: they steer horses, donkeys, camels, pigs
  and striders (with the stick in the bag), boats and minecarts, and never ride a player-owned
  dragon (wild/unowned dragons are allowed; player-owned tamed animals, bikes and cars may be
  ridden). Trips longer than `longTravelDistance` (default 150 blocks) look nearby for an allowed
  ride first. Item tooltips are parsed into use plans ("right-click to…", "press V to…"); right-click
  goes through the fake player, and keybinds are learned by watching a real player's key press and
  replaying the serverbound packet (or a per-mod adapter). Ways that keep failing are marked
  unusable. Habit learning watches what you farm/chop/mine and idle following companions may join in.
  Automatic habit help and auto-mounting when you ride off are gated by `AiBudget.isActive`. All of
  it is toggleable in `config/tradeofimmersion-skills.json`. `/npcskills habits|items|mounts|reload`.
  Vehicle mods (bikes/cars/planes) have generic stub adapters; a real per-mod adapter can replace
  them. Unit tests cover mount rules, the distance trigger, tooltip parsing, action planning, key
  packet correlation and habit scores.

- **Phase 2 MCA life, pregnancy, marriage and relationships.** MCA fires no life-event hooks, so a
  snapshot watcher plus mixins detect marriages, engagements, births, pregnancies, deaths, gifts,
  mood and heart changes on nearby villagers; those become NPC memory and prompt context (and a
  Kagrenac `relationship` / `world_note` log). AI companions join MCA's family tree, so they can
  date, get engaged and marry in all four directions (companion-player, companion-companion,
  companion-villager, villager-companion), reusing MCA's marriage records. MCA's bouquet, engagement
  ring, wedding ring and divorce papers work on companions; `/npc romance ...` covers the rest.
  Affection, jealousy (flirting or gifting others) and drift from neglect drive proposals, break-ups
  and divorce. Close relatives can't pair (siblings, parents/children, grandparents, aunts/uncles,
  first cousins by default; `kinBlockDepth` is configurable). Pregnancy starts from MCA's normal
  procreate step (and companion procreation) but goes through phases (default 3 in-game days each)
  instead of handing over the baby item immediately; the item (or MCA's spawned child, for
  villager-villager gestation) arrives at birth. A persistent Pregnant effect, growing belly on the
  MCA/player model, slowness/hunger/nausea/mood swings, and a miscarriage toggle are all
  configurable in `config/tradeofimmersion-life.json`. Unit tests cover the kinship check,
  relationship math and the pregnancy state machine.

## 0.3.9
- **Architectury API is bundled** (jar-in-jar) in both the NeoForge and Fabric jars, so you no longer need
  to install Architectury separately. MCA Reborn is the only required content mod. If you already have
  Architectury API 13.0.8 or newer in `mods/`, the loader uses that copy. Architectury API 13.0.8 is
  LGPL-3.0; the bundled copy can be replaced by installing it yourself. Source:
  https://github.com/architectury/architectury-api
- Fabric still requires Fabric API (a standard Fabric dependency; MCA Reborn and Architectury both need it).
  It is not bundled, to avoid clashing with the copy you already have.

## 0.3.8
- **NPC dialogue box.** Companion and MCA villager lines (including MCA's own villager lines) show in a box on the
  screen instead of the main chat: an MCA-style dark panel with a gold frame, the speaker's name on a tab, names in
  colour (companions blue, villagers gold, you grey), and lines that fade out after `dialogueBoxLineSeconds`.
  Position, size, scale, opacity and timing are configurable; `mirrorToChat` also copies lines into chat. The
  client tells the server it has the box (`dialogue_hello`), and only then does the server send companion lines as
  `dialogue_line` payloads instead of chat; players without the mod or with `dialogueBox: false` still get chat.
  MCA villager lines are moved into the box on the client by an optional mixin on MCA's
  `ClientHandlerImpl.handleVillagerMessage` (MCA's own villager text-to-speech still runs).
- **Talk field.** **V** (or **Enter** while looking at an NPC) opens a talk field for the NPC under the crosshair,
  the one you look towards, or the last one that spoke; **Tab** cycles nearby NPCs, the wheel and PageUp/PageDown
  scroll back, **H** opens the scroll-back. MCA's interaction screen gets a **Talk (AI)** button. The companion
  menu's talk line uses the same path. Lines are sent with a `dialogue_talk` payload and never touch the main chat.
- **Talking to MCA villagers directly:** a typed or spoken line to a villager is answered by this mod's AI backend
  with its MCA profile (personality, mood, profession, hearts with you) and saved conversation.
- **Push-to-talk speech to text.** Hold **B** (rebindable) to record 16 kHz mono WAV with `javax.sound.sampled`
  (`sttMicDevice`, at most `sttMaxSeconds`). The recording goes to the Minecraft server in 30 KB `stt_chunk`
  payloads (1 MB cap, one at a time per player), and the server sends it to Kagrenac's `listen.php` (or to an
  OpenAI-compatible `sttUrl`). The transcript is said to the NPC (`sttAutoSend`) or put in the talk field.
  "Listening..." with a level meter and "Transcribing..." show in the box; no microphone, speech input off, a
  server without the mod and service errors are reported there, with typing as the fallback. `sttMode: "direct"`
  lets a single-player game call an STT URL itself. `/npc stt` shows the setup and the last result.
- **Kagrenac server 0.3.8-toi:** `listen.php` uses a new `lib/stt.php` with the providers `parakeet` (DwemerDistro,
  port 8022, `/v1/audio/transcriptions`), `fasterwhisper` (port 9876), `openai` (any OpenAI-compatible
  transcription API, optional key on **API keys**), `whispercpp` (`/inference`) and `auto` (finds a running
  DwemerDistro service). The **Voice** page lists the new providers, shows which services are running and can
  record 5 seconds from the browser's microphone for a test. New CI test with a Parakeet / faster-whisper /
  whisper.cpp stub (`tests/stt_test.php`).
- Unit tests (JUnit) for WAV building, chunk assembly, the STT HTTP client against a stub server, and the box
  position; a dev client run checked the box, the talk screen, MCA's Talk button, a typed villager talk, a fake
  push-to-talk recording through the server, and the chat fallback.

## 0.3.7
- **Companions use MCA Reborn's villager model by default.** Every companion, new or existing, renders like an MCA
  villager: MCA's model with its skin, face, clothes and hair layers, its genes (size, width, skin and hair colour,
  breasts) and traits. The server picks the look the way MCA does when a villager spawns (genes from the biome,
  traits, a body skin, clothes and hair for the companion's gender, sometimes dyed hair), saves it in
  `companion_bodies.json` and syncs it, so every player sees the same companion. Existing companions get a look the
  first time they load; a look made with MCA's editor is kept (only blank clothes or hair are filled in).
  Changing the gender (`/npc gender`) picks new clothes and hair for it.
- Sized like MCA villagers (gene size/width, no player 0.9375 scale). Armor uses MCA's armor model (covers the
  breasts); held items, shields and bows work as before. The name tag now shows like on MCA villagers (within MCA's
  `nameTagDistance`, `showNameTags`), not only when you look straight at the companion.
- **MCA Body Shapes** (optional): its sliders already shape companions (it hooks MCA's
  `PlayerEntityExtendedModel`); companions now also get a random body shape like villagers do, and its height slider
  is applied. Reflection only, never required.
- `/npc skin <npc> player` (or any player skin) opts a companion out; `/npc skin <npc> mca` switches back;
  `/npc skin <npc> random` rolls a new MCA look. `/npc spawn <name> <gender> <skin>` with a skin spawns with a player
  skin. `companionAppearance` defaults to `mca_generated`; older configs are moved to it once
  (`companionAppearanceDefaultsVersion`). The client no longer randomizes hair or clothes itself (that made players
  see different companions).
- MCA: Female Gender Physics compat textures the breasts from the per-companion look, not the client config.
- No server (Kagrenac) changes.

## 0.3.6
- **Fix: gifting a Poké Ball to an MCA villager crashed the game** when "MCA: Cobblemon" 1.0.1 (`mca_cobblemon`)
  is installed. That addon was built when MCA's `Personality` was an enum; MCA 7.7.36 made it a registry class, so
  its dialogue code hit `NoSuchMethodError: Personality.values()` the first time a villager caught or sent out a
  Pokémon (or picked a Cobblemon chat line), and the server tick crashed. A small optional mixin (only applied when
  `mca_cobblemon` is present) replaces that lookup with the same personality mapping keyed on the personality id.
  NeoForge only; no server changes.

## 0.3.5
- **Companion menu on right-click** (MCA-style): Follow / Stay / Wander, Inventory, Give held item, Edit (MCA
  editor), Clothes (needle and thread), Hair (comb), Voice, and a line to talk to the companion. Shift + right-click
  still opens the bag. `companionMenuOnRightClick: false` restores the old clicks. MCA's own interaction screen
  needs an MCA villager entity (its brain, memories and family tree), so companions get this menu instead.
- **MCA's villager editor, needle and thread, and comb work on companions.** MCA's real screens open on the
  companion. Two small mixins answer MCA's editor requests for companions and apply what it saves: name, gender,
  genes, personality, traits, and the skin, face, clothes, hair and colors. These are saved in the world
  (`companion_bodies.json`) and synced to all players. Editing the look switches that companion to the MCA
  villager look; `/npc skin <npc> player|mca` switches back and forth. New config keys: `mcaEditorItemForEveryone`
  (default off).
- **A voice profile for every NPC** (companions and MCA villagers), kept on the Kagrenac server (migration
  `011_npc_voices`). Each NPC automatically gets a distinct PocketTTS speaker on its first line (female or male
  when the speaker names say so) and keeps it. Change it with the menu's Voice picker, `/npc voice
  list|show|set|auto|pitch|language`, or the dashboard. Pitch is applied by the game. New config key:
  `villagerVoiceForEveryone`.
- **Dashboard: Configuration > NPC voices.** Lists the NPCs with their voice, language and pitch, lets you upload a
  voice sample (WAV; MP3/OGG/FLAC when ffmpeg is installed), or a **zip of samples** that are all added at once,
  with a per-file result table. You can optionally give each sample to the NPC with the same name (`Steve.wav` goes
  to Steve). Samples are stored in `config/voices/` and sent to PocketTTS `POST /upload_sample`. Changes need the
  server token. Zips are checked for path traversal, links, encryption and size. PHP's upload limit is shown on
  the page.
- Server 0.3.5-toi: `npc_voice.php` (game endpoint for `/npc voice`), `speak.php` accepts `npc_name` and
  answers `X-Voice-Pitch`, capability `npc_voices`. Includes the plugins work below (it had not been released).

## Unreleased (folded into 0.3.5)
- **Server plugins:** a Plugins page on the dashboard (Configuration) where you can enable, disable,
  configure, install (zip or GitHub URL) and remove server plugins.
  - Each plugin is a folder with `plugin.json` and `plugin.php`. Hooks: prompt or context injectors,
    extra allowlisted NPC actions, and `game_event` handlers.
  - Enable state and settings are stored in the database (migration `010_plugins`).
  - User-installed plugins live in `config/plugins/`, next to the private config, so a DwemerDistro
    launcher update keeps them and Core's web protection (which already denies `config/` and `lib/`)
    does not serve the PHP. Bundled examples live in `lib/plugins/bundled/`.
  - Install and other changes need the server token. The page warns that plugins run code on the
    server. Zips are checked for a valid manifest, path traversal, symlinks and unexpected files.
  - Shipped examples: **Mod item knowledge** (configurable facts in the prompt) and **Sample wave
    action** (`[ACTION:wave]`). The Minecraft client offers `plugin_actions` from `health.php` and
    treats unknown plugin actions as a simple gesture.
  - Authoring guide: [kagrenac-server/docs/PLUGINS.md](kagrenac-server/docs/PLUGINS.md).

## 0.3.4
- **Minime and TXT2VEC** (optional, off by default): Kagrenac can use DwemerDistro's local text helpers on port 8082, the same way CHIM does.
  - Minime (`GET /extract?text=...`, optional `GET /command`) decides whether a line needs a memory lookup and can hint an action. The language model is the fallback if Minime is off or misses.
  - TXT2VEC (`POST /embed` with `{"text":"..."}`) embeds diary notes and game events so a turn can recall the most relevant ones, not only the newest. It is also a fact-embeddings provider.
  - Vectors are stored in Postgres (a pgvector column when the extension is available, otherwise a JSON float array with cosine similarity in PHP). Migration `009_memory_vectors` is safe to run more than once.
  - Dashboard: **Configuration > Minime & TXT2VEC** has toggles, a status probe and test buttons. Start the service in the launcher, then turn each one on and press Reindex.
- Server 0.3.3-toi. No mod code changes; the version moves with the server release.

## 0.3.3
- **Voice works with the DwemerDistro launcher's PocketTTS (port 8024).** The server used to send speech to
  `http://127.0.0.1:8086/v1/audio/speech` (the audio.cpp build), which the launcher's PocketTTS does not have
  (HTTP 404). It now speaks its XTTS-style API the way CHIM does: `POST /tts_to_audio` with
  `{"text", "speaker_wav", "language"}`, a WAV back, and speakers from `GET /speakers_list`.
  - New `tts.provider` values: `auto` (new default; finds PocketTTS on `tts.url`, default
    `http://127.0.0.1:8024`, then ports 8020 and 8086 of that host) and `xtts` (also `dwemer-pockettts`).
  - An old `pockettts` setting on 8086 falls over to the PocketTTS it finds, once per line.
  - A voice PocketTTS does not have falls back to `tts.voice`, then to its first speaker. New `tts.language`
    (default `en`; blank keeps the model PocketTTS has loaded).
  - Voice hints pick among PocketTTS's real speakers (CHIM names such as `femalenord`/`malebrute` too).
- Dashboard **Voice** page: provider choice, a **Speaker** list from PocketTTS, language, what each voice hint
  picks from, and a voice hint in the **Speak** test.
- Server 0.3.2-toi. No mod code changes; the version moves with the server release.


## 0.3.2
- **DwemerDistro launcher listing:** the server is now its own repository,
  [yucktheslime/toi-kagrenac-server](https://github.com/yucktheslime/toi-kagrenac-server), published from
  `kagrenac-server/`. It has a manifest version 2, the GitHub topic `kagrenac-mod` and stable releases.
  - It shows in **Mods > Custom mods > Browse mods** (search `Trade of Immersion`).
  - **Install server** installs it; **Install** also puts the NeoForge jar into the modpack's `mods/` folder.
  - Once installed, it is listed under **Custom mods** with update, backup and dashboard links.
- Launcher installs live at `http://127.0.0.1:19000/TradeOfImmersionServer` (database `custom_trade_of_immersion`).
  This is the new default `kagrenacBaseUrl`.
- The mod reads the launcher's private pairing file `mods/tradeofimmersion-kagrenac.json` (URL and token).
  - It is used when `kagrenacToken` and the env var are empty and `kagrenacBaseUrl` is the default.
  - On a first start with a pairing file, `aiBackend` is set to `kagrenac`.
- **Fix (security):** the 0.3.0 `deploy_toi.sh` protected `/custom-mods/trade-of-immersion` but copied the server to
  `/custom-mods/TradeOfImmersionServer`, so `config/config.php` answered HTTP 200 there.
  - The script now installs to the protected `/custom-mods/trade-of-immersion` and moves an old copy there.
  - It fails unless `config/`, `lib/`, `scripts/` and `sql/` answer 403.
- New `scripts/move_to_launcher.sh` moves a manual install's database, settings and token into the launcher install.
- Server 0.3.1-toi.

## 0.3.1
- **Optional hosted server:** Kagrenac still runs on your PC by default. A Minecraft server elsewhere (Bisect or
  any host) can now use it through an https tunnel: `kagrenacBaseUrl` accepts any http/https URL, and
  `kagrenacToken` can be set in the config (the `TOI_KAGRENAC_TOKEN` env var overrides it).
  - A remote URL requires a token (only the health check is sent without one). Plain http over the internet is
    warned about, and the token is never logged. The dashboard refuses requests that come through a tunnel.
  - Guide: [Optional: connect a hosted server](docs/KAGRENAC_SETUP.md#10-optional-connect-a-hosted-server-bisect-etc).
- **Event forwarding:** player, companion and MCA villager deaths (with the death message and place), boss kills,
  kills by companions and fights are sent to Kagrenac. Optionally ordinary mob kills too (`kagrenacLogMobKills`).
  - Sent in the background through a bounded queue (`kagrenacEventQueueSize`). They are retried with backoff
    (`kagrenacRetryMaxSeconds`) while Kagrenac is unreachable and marked "(N min ago)" when they arrive late.
  - Warnings are rate-limited to once a minute.
- **Fallback while Kagrenac is unreachable:** `kagrenacFallback` = `line` (default: a short in-character line
  now and then), `none`, `openai` (OpenRouter from the server) or `mock`.
- **Clean chat:**
  - Events never go to chat. NPC lines only reach nearby players (`npcChatRadius`) and the owner (`npcChatOwnerRadius`).
  - AI errors stay in the console (`chatShowAiErrors`), and command results are no longer echoed to other ops
    (`chatOpFeedback`).
  - The companion death notice goes to the owner only (`chatCompanionDeathNotice`).
  - `/npc ai status` is for ops (`statusForEveryone`).
- **Voice through the server:** the Minecraft server fetches the speech from Kagrenac and streams it to nearby
  players. Clients no longer need the URL or the token. `voicePlay: false` mutes it per player.

## 0.3.0
- **Kagrenac is the CHIM-style brain:** a full protocol v1 client (`aiBackend: kagrenac`, `/npc ai preset kagrenac`).
  - All 13 actions go through the allowlisted action mechanism: the server allowlist, then client validation
    (4 per reply, `target_id` must be the NPC, argument pattern), with `result.php` reports.
  - `turn.php` carries game context: location, coordinates, dimension, weather, nearby creatures, things and villagers.
  - `event.php` gets deaths, attacks and damage, gifts, villager conversations, MCA family changes and action outcomes.
  - `decision.php` picks who answers. `cancel.php` runs on interruption, and stale replies are dropped.
  - Companion and MCA villager bios (personality, profession, family) are pushed to the dashboard (`npc_bio.php`).
- **Bundled server** `kagrenac-server/`: the Kagrenac template (GPL-3.0-only) adapted for Minecraft.
  - 13 actions with arguments, extra event types, recent events in the prompt, game bios, voice hints.
  - Configured for OpenRouter Gemma; `scripts/deploy_toi.sh` installs it into DwemerDistro.
  - `scripts/smoke_minecraft.sh` tests it.
- **Voice** (off by default, `voiceEnabled`): `speak.php`/PocketTTS replies streamed positionally from the NPC on the
  Voice/Speech channel. Each NPC keeps a stable per-gender voice. Villagers are voiced too (`voiceVillagers`).
- New commands: `/npc ai preset`, `/npc ai cancel`, `/npc ai bios`. `/npc ai status` shows the Kagrenac health, the
  token state and the session.
- Guide: [docs/KAGRENAC_SETUP.md](docs/KAGRENAC_SETUP.md) (Windows/CurseForge).
- The default `kagrenacBaseUrl` is now `.../custom-mods/TradeOfImmersionServer`. Set it back if you run the plain template.
- Fix: eating reported "ate Air".

## 0.2.1
- Renamed everything to **A Trade of Immersion**: mod id `mcaplayer2` -> `tradeofimmersion`, Java package
  `dev.yucktheslime.mcaplayer2` -> `dev.yucktheslime.tradeofimmersion`, command `/mcaplayer2` -> `/toi`,
  config `config/mcaplayer2.json` -> `config/tradeofimmersion.json`, world data `data/mcaplayer2/` ->
  `data/tradeofimmersion/`, env var `MCAPLAYER2_API_KEY` -> `TOI_API_KEY`, jars `a-trade-of-immersion-<loader>-<ver>.jar`,
  repository `mca-player2-bridge` -> `a-trade-of-immersion`.
- One-time migration (copy) of the old config, skins folder and per-world data; old env var still read.
- NeoForge registry aliases `mcaplayer2:companion` / `mcaplayer2:companion_spawn_egg` -> new ids.

## 0.2.0
- Own AI companion entity (inventory, item use, riding/steering, combat, memory, item learning, villager talk);
  OpenAI-compatible / Kagrenac / mock backends. Dropped the Player2, PlayerEngine and Player2NPC dependencies.
- Display name "A Trade of Immersion".

## 0.1.0 - 0.1.3 (as "MCA-Player2 Bridge")
- Bridge between Player2NPC/PlayerEngine companions and MCA Reborn villagers: villager conversations with memory,
  owned-pet context, MCA body for companions, MCA: Female Gender Physics compat.
