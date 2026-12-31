package dev.yucktheslime.tradeofimmersion.portrait;

import com.google.gson.JsonParser;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.conczin.mca.entity.ai.Genetics;
import net.conczin.mca.entity.ai.Traits;
import net.conczin.mca.resources.FaceList;
import net.conczin.mca.resources.data.skin.LayeredHair;
import net.conczin.mca.resources.data.skin.SkinListEntry;
import net.minecraft.server.level.ServerLevel;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Server-only portrait source for genuine MCA villagers. Uses installed built-in MCA textures;
 * never reads player skin APIs, client screenshots, URLs, files in a player's directory or an
 * immersive library image. Resource packs may replace a built-in texture on an individual client;
 * the dashboard describes its portrait as the server's built-in appearance preview.
 *
 * Called only within existing bounded Kagrenac bio sweep. No new tick hook or full world scan.
 */
public final class McaPortrait {
    private static final int PER_SWEEP = 4;
    private static final int MAX_NPCS = 1024;
    private static final int MAX_TEXTURES = 192;
    private static final String SKIN_PALETTE = "textures/colormap/villager_skin.png";
    private static final String HAIR_PALETTE = "textures/colormap/villager_hair.png";
    private static final int NATURAL_TINT = 0xff000000;
    private static final int WHITE = 0xffffffff;
    private static final Map<String, BufferedImage> TEXTURES = lru(MAX_TEXTURES);
    private static final Map<UUID, Entry> CACHE = lru(MAX_NPCS);
    private static List<String> faces;
    private static long sequence;
    private McaPortrait() {}

    private static <K,V> Map<K,V> lru(int size) {
        return new LinkedHashMap<>(size, 0.75f, true) {
            @Override protected boolean removeEldestEntry(Map.Entry<K,V> eldest) {
                return size() > size;
            }
        };
    }

    private enum State { PENDING, CONFIRMED, FAILED }
    private record Signature(PortraitRaster.Spec layers, boolean geometry, float headScale, float aspect) { }
    private record Entry(Signature spec, String rgb, long sequence, State state) { }
    /** Opaque token used by the sync completion; RGB is null for no change, "" for unavailable. */
    public record Update(UUID npcId, String rgb, long sequence) {}

    public static synchronized void reset() {
        CACHE.clear();
        TEXTURES.clear();
        faces = null;
    }

    /** One budget per existing room/bio sweep, retained only for that call. */
    public static final class Sweep {
        private int remaining = PER_SWEEP;
        private final boolean geometry;
        public Sweep() { this(false); } // original 8x8 protocol compatibility
        public Sweep(boolean geometry) { this.geometry = geometry; }

        /**
         * Read the actual live server entity. Return null for no transfer.
         * Without a valid built-in face, explicitly mark unavailable so stale portraits are not
         * retained after an operator switches the NPC to a custom texture.
         */
        public Update prepare(VillagerEntityMCA villager) {
            if (villager == null || !villager.isAlive() || !(villager.level() instanceof ServerLevel)) return null;
            synchronized (McaPortrait.class) {
                UUID uuid = villager.getUUID();
                Entry cached = CACHE.get(uuid);
                // Do not send a newer revision until the previous request settles.
                if (cached != null && cached.state() == State.PENDING) return null;
                Signature spec = captureSignature(villager, geometry);
                if (cached != null && java.util.Objects.equals(spec, cached.spec())) {
                    if (cached.state() == State.CONFIRMED || remaining <= 0) return null;
                    remaining--;
                    return pending(uuid, cached.spec(), cached.rgb());
                }
                if (remaining <= 0) return null;
                remaining--;
                String rgb = (geometry
                        ? StockHeadRaster.render(spec.layers(), McaPortrait::texture, spec.headScale(), spec.aspect())
                        : PortraitRaster.render(spec.layers(), McaPortrait::texture)).orElse("");
                // A changed appearance can flatten to identical head pixels. Avoid a needless
                // upload while keeping the signature current.
                if (cached != null && cached.state() == State.CONFIRMED && cached.spec().geometry() == spec.geometry() && rgb.equals(cached.rgb())) {
                    CACHE.put(uuid, new Entry(spec, rgb, cached.sequence(), State.CONFIRMED));
                    return null;
                }
                return pending(uuid, spec, rgb);
            }
        }
    }

    private static Update pending(UUID id, Signature spec, String rgb) {
        long version = ++sequence;
        CACHE.put(id, new Entry(spec, rgb, version, State.PENDING));
        return new Update(id, rgb, version);
    }

    public static synchronized void confirm(Update update) { settle(update, State.CONFIRMED); }
    public static synchronized void retry(Update update) { settle(update, State.FAILED); }

    private static void settle(Update update, State state) {
        Entry old = CACHE.get(update.npcId());
        // An older failed request must not invalidate a newer appearance or world cache.
        if (old != null && old.sequence() == update.sequence() && old.state() == State.PENDING)
            CACHE.put(update.npcId(), new Entry(old.spec(), old.rgb(), old.sequence(), state));
    }

    private static Signature captureSignature(VillagerEntityMCA villager, boolean geometry) {
        PortraitRaster.Spec layers = specification(villager);
        if (!geometry || layers == null) return new Signature(layers, geometry, 1f, 1f);
        try {
            // Server-authoritative age and genetic/trait width and height, not a client skin.
            float head = villager.getVillagerDimensions().getHead();
            float aspect = villager.getRawVerticalScaleFactor()/villager.getRawHorizontalScaleFactor();
            if (!Float.isFinite(head) || !Float.isFinite(aspect) || head < .25f || head > 3f
                    || aspect < .25f || aspect > 4f) return new Signature(null, geometry, 1f, 1f);
            return new Signature(layers, true, head, aspect);
        } catch (RuntimeException | LinkageError unsupported) {
            return new Signature(null, geometry, 1f, 1f);
        }
    }

    private static PortraitRaster.Spec specification(VillagerEntityMCA v) {
        try {
            var genes = v.getGenetics();
            var traits = v.getTraits();
            // Time-varying colours intentionally have no static portrait.
            if (traits.hasTrait(Traits.RAINBOW) || traits.hasTrait(Traits.RAINBOW_EYES)) return null;
            String skin = v.getSkin();
            if (skin == null || skin.isBlank()) {
                String gender = genes.getGender().getDataName();
                if (!gender.equals("male") && !gender.equals("female")) return null;
                skin = "mca:skins/skin/" + gender + "/" + Math.min(4, (int)(unit(genes.getGene(Genetics.SKIN)) * 5)) + ".png";
            }
            String face;
            FaceList current = FaceList.getInstance();
            float faceGene = unit(genes.getGene(Genetics.FACE));
            if (current != null) face = current.pick("normal", faceGene).toString();
            else {
                // Dedicated servers need not load client-side face catalogs; the installed
                // MCA jar supplies the same stock list and comparator used by its renderer.
                List<String> list = stockFaces();
                if (list.isEmpty()) return null;
                face = list.get(Math.min(list.size() - 1, (int)(faceGene * list.size())));
            }
            String clothes = v.getClothes();
            if (clothes != null && !clothes.isBlank() && v.isBurned()) {
                clothes = clothes.replace("/normal/", "/burnt/");
            }
            List<String> hair = new ArrayList<>();
            for (LayeredHair.Category category : LayeredHair.Category.RENDER_ORDER) {
                String id = v.getLayeredHair(category);
                if (id != null && !id.isBlank()) hair.add(id);
            }
            if (hair.isEmpty() && v.getHair() != null && !v.getHair().isBlank()) hair.add(v.getHair());
            if (!PortraitRaster.builtin(skin) || !PortraitRaster.builtin(face)
                    || (clothes != null && !clothes.isBlank() && !PortraitRaster.builtin(clothes))
                    || hair.stream().anyMatch(id -> !PortraitRaster.builtin(id))) return null;
            boolean albino = traits.hasTrait(Traits.ALBINISM);
            float a = albino ? 0.1f : 1f;
            int skinTint = v.getSkinDye();
            if (skinTint == NATURAL_TINT) skinTint = palette(SKIN_PALETTE, genes.getGene(Genetics.MELANIN)*a, genes.getGene(Genetics.HEMOGLOBIN)*a, v.getInfectionProgress());
            int hairTint = v.getHairDye();
            if (hairTint == NATURAL_TINT) hairTint = palette(HAIR_PALETTE, genes.getGene(Genetics.EUMELANIN)*a, genes.getGene(Genetics.PHEOMELANIN)*a, 0);
            boolean hetero = traits.hasTrait(Traits.HETEROCHROMIA);
            float brightness = 0.5f + unit(genes.getGene(Genetics.EYE_BRIGHTNESS));
            int eye = eyeTint(v.getEyeDye(), faceGene, albino, brightness);
            int left = hetero ? eyeTint(v.getEyeLeftDye(), (faceGene + 0.43f) % 1f, albino, brightness) : eye;
            return new PortraitRaster.Spec(skin, face, clothes, hair, skinTint, hairTint, eye, left, hetero);
        } catch (Exception | LinkageError unsupported) {
            // Optional appearance service. MCA/API changes must never break game dialogue.
            return null;
        }
    }

    private static float unit(float value) {
        if (!Float.isFinite(value)) throw new IllegalArgumentException("invalid gene");
        return Math.max(0f, Math.min(1f, value));
    }

    private static int palette(String name, float u, float v, float infection) {
        BufferedImage image = localImage(name, 32);
        if (image == null) throw new IllegalArgumentException("palette unavailable");
        int c = image.getRGB((int)(unit(v) * 31), (int)(unit(u) * 31));
        float shift = unit(infection);
        if (shift == 0) return c;
        float r = ((c >>> 16) & 255) * (1 - .3f * shift) - 25.5f * shift;
        float g = ((c >>> 8) & 255) * (1 + .3f * shift) + 25.5f * shift;
        return (WHITE & 0xff000000) | clamp((int)r) << 16 | clamp((int)g) << 8 | (c & 255);
    }

    private static int eyeTint(int dye, float gene, boolean albino, float brightness) {
        int color;
        if (dye != WHITE) color = dye;
        else if (albino) color = 0xffe8a0a0;
        else if (gene < .35f) color = blend(0xff3a98e8, 0xff4cb346, gene / .35f);
        else if (gene < .7f) color = blend(0xff4cb346, 0xffc29b35, (gene - .35f) / .35f);
        else color = blend(0xffc29b35, 0xff7c4825, (gene - .7f) / .3f);
        int rgb = color & 0xff000000;
        for (int shift : new int[]{16, 8, 0}) rgb |= clamp(Math.round(((color >>> shift) & 255) * brightness)) << shift;
        return rgb;
    }

    private static int blend(int a, int b, float f) {
        int result = 0xff000000;
        for (int shift : new int[]{16,8,0}) {
            int start = (a >>> shift) & 255, end = (b >>> shift) & 255;
            result |= clamp(start + (int)((end-start)*unit(f))) << shift;
        }
        return result;
    }

    private static int clamp(int x) { return Math.max(0, Math.min(255, x)); }

    private static BufferedImage texture(String id) {
        if (!PortraitRaster.builtin(id)) return null;
        return localImage(id.substring("mca:".length()), 64);
    }

    private static InputStream localAsset(String path) {
        // Only internally generated whitelisted paths enter here.
        return VillagerEntityMCA.class.getResourceAsStream("/assets/mca/" + path);
    }

    private static BufferedImage localImage(String path, int size) {
        if (TEXTURES.containsKey(path)) return TEXTURES.get(path);
        BufferedImage image = null;
        try (InputStream in = localAsset(path)) {
            if (in != null) {
                byte[] bytes = in.readNBytes(65537);
                // Inspect the PNG signature and header before asking ImageIO to decode.
                if (bytes.length >= 24 && bytes.length <= 65536
                        && bytes[0] == (byte)137 && bytes[1] == 'P' && bytes[2] == 'N' && bytes[3] == 'G'
                        && bytes[12] == 'I' && bytes[13] == 'H' && bytes[14] == 'D' && bytes[15] == 'R'
                        && java.nio.ByteBuffer.wrap(bytes, 16, 4).getInt() == size
                        && java.nio.ByteBuffer.wrap(bytes, 20, 4).getInt() == size) {
                    BufferedImage read = ImageIO.read(new ByteArrayInputStream(bytes));
                    if (read != null && read.getWidth() == size && read.getHeight() == size) image = read;
                }
            }
        } catch (Exception | LinkageError ignored) { }
        TEXTURES.put(path, image); // bounded cache, including no-asset results
        return image;
    }

    private static List<String> stockFaces() {
        if (faces != null) return faces;
        faces = List.of();
        try (InputStream in = localAsset("eyes/normal.json")) {
            if (in == null) return faces;
            byte[] data = in.readNBytes(16385);
            if (data.length > 16384) return faces;
            var arr = JsonParser.parseString(new String(data, StandardCharsets.UTF_8)).getAsJsonObject().getAsJsonArray("textures");
            if (arr == null || arr.isEmpty() || arr.size() > 64) return faces;
            List<String> list = new ArrayList<>();
            for (var value : arr) {
                String id = value.getAsString();
                if (!PortraitRaster.builtin(id) || !id.startsWith("mca:skins/face/normal/")) return faces;
                list.add(id);
            }
            list.sort(SkinListEntry::compareIdentifiers);
            faces = List.copyOf(list);
        } catch (Exception | LinkageError ignored) { }
        return faces;
    }
}
