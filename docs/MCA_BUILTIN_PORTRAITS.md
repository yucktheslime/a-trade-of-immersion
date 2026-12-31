# MCA built-in NPC portrait preview

The dashboard stores a small server-composited portrait with the actual MCA villager UUID.
This is not a screen capture and it never accepts a player image or a client portrait network
packet. It is the front of the stock MCA head, using the villager's live appearance IDs, genetics,
assigned colours and bundled hair/clothing/face textures from the installed MCA mod. It isn't a
3-D model render. An individual player's resource pack can alter the same asset ID and their view
may differ; the label must therefore say **Built-in MCA appearance preview**, not claim to show
what a particular client has rendered. External immersive-library images, resource-pack-only IDs,
other namespaces, unresolvable stock assets and animated rainbow colours deliberately have
no static preview. No default face is substituted.

## Protocol

On health.php, backend capability mca_builtin_portraits permits npc_bio.php to accept optional
portrait_rgb with each MCA record. Its NPC id must be lowercase v-UUID; companions and players
are not accepted. Only an array of exactly 64 integer RGB24 pixels (0..16777215) ordered
left-to-right/top-to-bottom is accepted. A deliberately empty array removes a stale portrait.
An omitted field means leave previously stored portrait alone (old client compatibility).

The game does not read any client uploads or introduce an upload command. It sources only live
server-side VillagerEntityMCA instances already examined by the existing near-player bio sync;
the server token authenticates the existing trusted gameplay client boundary. As with the other
game-written bio fields, a holder of that token is trusted to represent its server honestly.
Do not distribute the bearer token to untrusted players.

The PHP API validates all rows first, stores the portrait as fixed 384-character RGB hex next to
the bio UUID in a new relational table, and only writes if different. It doesn't overwrite operator
biographies or leak portrait pixels into model context, history, prompts or logs. The existing
local/trusted-authenticated-proxy dashboard gate guards ui/npc_portrait.php?npc_id=v-UUID.
That route returns a fresh generated opaque 8x8 RGB PNG or 404; never a filesystem path,
external URL, uploaded PNG or untrusted image chunk. Use CSS image-rendering: pixelated to
display it at a larger size, with initials or a clearly labelled unavailable placeholder on 404.

The existing kagrenacSyncBios setting must be on. Work piggybacks on the 30-second bio sweep:
no additional entity scan/tick hook, and at most four thumbnails per sweep (including retries/
unavailable markers). Appearance signature/RGB cache is bounded; a thumbnail only serializes
when appearance changed, with retry on request failure. A server restart may re-submit once;
DB updates remain idempotent. A missing capability on an older backend means no portrait
calculation/transfer. Backend migration 012_npc_portraits is required for the capability.
Do not apply migrations or pair a game with a live backend without the owner approving that rollout.

## Validation

- JUnit: PortraitRasterTest checks no arbitrary/custom paths, missing/partial assets, exact eye and
  outer hair tinting, unchanged output.
- Pure raster smoke using the exact MCA NeoForge mod artifact mca-7.7.36-beta.3+1.21.1.jar,
  SHA256 de4763d34a41cb84ffa392b87cdb23191beddda2323b56552a1a2fcd7c436fc3.
  No assets are copied or shipped with this mod.

      mkdir -p /tmp/portrait-classes
      javac -d /tmp/portrait-classes common/src/main/java/dev/yucktheslime/tradeofimmersion/portrait/PortraitRaster.java
      java -cp /tmp/portrait-classes scripts/PortraitSmoke.java /path/to/exact/mca.jar

  A JRE with jdk.compiler but no wrapper can run java -m jdk.compiler/com.sun.tools.javac.Main instead of javac.

- PHP: php tests/npc_portraits_test.php (standalone backend) or
  php kagrenac-server/tests/npc_portraits_test.php (embedded). Fixed PNG, numeric bounds, ID and
  type validation regression tests; a disposable PostgreSQL/HTTP fixture is required for
  migration, authenticating requests, update/no-change/clear, and local dashboard read tests.
- Full game-side MCA source compile/native test and matching actual in-game client view are
  still required; this pure raster test on a pinned MCA jar is not an in-game visual proof.
