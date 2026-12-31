# Stock MCA head geometry previews

The original flat 8x8 head texture omitted side/crown/back UVs and shoulder geometry. A synthetic test
villager additionally omitted the actual MCA layered hair BASE part. The corrected renderer preserves
the real villager's selected hair IDs (including intentional bald styles) and projects the stock
MCA 7.7.36 normal PlayerModel head, hat, torso and shoulder cuboids with actual texture data in a
neutral three-quarter pose. Geometry uses the published stock layer extents from the installed mod:
skin 0, face .01, clothing .0625, hair .125, hair hat extent .3 versus ordinary hat .5. The head
fits in the canvas including the crown and side; shoulders are purposefully framed, not full body.
Age head scale and genetic/trait model aspect are from live server MCA dimensions. This is a
software thumbnail of stock appearance, not a player/client framebuffer capture or exact 3-D
shader/resource pack view. Armor, actual pose, custom library images and client-only model/resource
pack overrides are not captured. Unsupported/missing assets yield an unavailable placeholder,
not guessed skin or added hair.

Backend capability mca_stock_geometry_portraits accepts optional portrait_pixels: exactly 1024
integers 0..16777215, or -1 for a fully transparent pixel, or [] to clear the stored portrait.
Existing 8x8 portrait_rgb stays supported when paired with an older backend; neither field is ever
interpreted as a path, URL, image file, or upload. The game selects new mode only when advertised.
The paired server uses migration 013_mca_geometry_portraits and stores exactly one legacy RGB
or geometry RGBA portrait per MCA UUID. The existing protected no-store dashboard route produces
a fixed 8x8 RGB or 32x32 RGBA PNG. Old stored portraits remain readable until the next native
villager sync. No live upgrades are automatically applied.

Rendering and upload remain limited to four changed portraits per existing 30s bio sweep.
The previous cache/ack/retry and safe body size rules remain. All unused pixels have canonical
zero RGBA, so no arbitrary alpha/chunks/metadata. New mode is ~8 KiB per portrait before transport
overhead; the existing UTF-8 batch byte ceiling retains the 16 KiB HTTP limit.
