# MCA Body Shapes (standalone NeoForge mod)

Minecraft 1.21.1, NeoForge 21.1.x, MCA Reborn 7.7.x. Trade of Immersion is **not required**. Optional existing companion appearance and pregnancy integration is enabled only if TOI is installed. MCA's normal identity, clothing, relationships and native editor are unmodified.

The mod keeps its original mcabodyshapes registration, body-shape data attachments, config paths and mod ID. Its existing clothed adult-only shaping features now reside in this independent module. It conservatively defers to Hearthwright as a full body owner, Wildfire for players, and to MCA Female Gender Physics for player chest rendering if enabled. Existing NPC per-model preferences are retained; the optional integration must still be tested in actual modpacks. Other whole-body renderer IDs can be listed in externalBodyOwners to defer safely. No claim of compatibility with unknown third-party mods.

## Upgrade safely

1. Back up the world and use a copied profile.
2. Remove the old TOI bundled jar. Use the new TOI core and the separate MCA Body Shapes jar together if you want to preserve your existing body attachments.
3. Never install the old bundled jar alongside the standalone one; both declare the same mod ID.
4. TOI core can run without the body mod. If you open and resave a world without the body mod, unknown attachments may not survive; keep your backup.
5. The optional pregnancy slider is only available with TOI pregnancy phases. MCA pregnancy mechanics and existing MCA data are not replaced.

Build: ./gradlew :bodyshapes:build. Use its remapped runnable jar, not the sources/dev artifact. License notices are retained.
