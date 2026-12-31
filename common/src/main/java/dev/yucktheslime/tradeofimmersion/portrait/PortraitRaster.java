package dev.yucktheslime.tradeofimmersion.portrait;

import java.awt.image.BufferedImage;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;

/**
 * A small, original CPU thumbnail compositor for the server's bundled MCA texture assets.
 * It has no Minecraft/client dependency, accepts no URL, path, image upload or screenshot.
 * Inputs are 64x64 local texture layers; output is only the opaque 8x8 front of the head.
 * The displayed PNG is generated from those 64 RGB pixels on the dashboard server.
 */
public final class PortraitRaster {
    private static final int FACE_SIZE = 8;
    private static final Pattern ID = Pattern.compile(
            "mca:skins/(skin|face|hair|layered_hair|clothing)/[a-z0-9_.-]+(?:/[a-z0-9_.-]+)*\\.png");
    private static final int WHITE = 0xffffffff;

    private PortraitRaster() {}

    public interface Assets {
        BufferedImage image(String id);
    }

    public record Spec(String skin, String face, String clothing, List<String> hair, int skinTint,
                       int hairTint, int eyeTint, int leftEyeTint, boolean heterochromia) {
        public Spec {
            hair = List.copyOf(hair);
        }
    }

    public static boolean builtin(String id) {
        if (id == null || id.length() > 180 || !ID.matcher(id).matches()) return false;
        for (String part : id.split("/")) if (part.equals(".") || part.equals("..")) return false;
        return true;
    }

    /**
     * No guessed fallback: if one of the assigned layers is not an available bundled asset,
     * return empty so the dashboard can explicitly display an unavailable portrait.
     */
    public static Optional<String> render(Spec spec, Assets assets) {
        if (spec == null || spec.hair().size() > 5) return Optional.empty();
        if (!builtin(spec.skin()) || !builtin(spec.face())
                || (spec.clothing() != null && !spec.clothing().isBlank() && !builtin(spec.clothing()))
                || spec.hair().stream().anyMatch(id -> !builtin(id))) return Optional.empty();

        BufferedImage skin = assets.image(spec.skin());
        BufferedImage face = assets.image(spec.face());
        if (!layer(skin) || !layer(face)) return Optional.empty();
        int[] head = new int[FACE_SIZE * FACE_SIZE];
        int[] hat = new int[FACE_SIZE * FACE_SIZE];
        // Preserve vanilla skin UV's separate frontal head and hat slices, compositing them in
        // MCA's order. Only these 64 pixels ever leave this method.
        applyHead(head, hat, skin, spec.skinTint());
        int split = faceMidpoint(face);
        if (split < 0) return Optional.empty();
        for (int y = 0; y < FACE_SIZE; y++) {
            for (int x = 0; x < FACE_SIZE; x++) {
                int px = face.getRGB(x + 8, y + 8);
                int alpha = px >>> 24;
                if (alpha == 0) continue;
                int red = (px >>> 16) & 255, green = (px >>> 8) & 255, blue = px & 255;
                int max = Math.max(red, Math.max(green, blue));
                int min = Math.min(red, Math.min(green, blue));
                boolean white = alpha == 1 || (alpha == 255 && min >= 160 && max - min <= 32);
                int tint = white ? WHITE : (max < 32 ? 0xff808080
                        : spec.heterochromia() && x + 8 >= split ? spec.leftEyeTint() : spec.eyeTint());
                head[x + FACE_SIZE * y] = over(head[x + FACE_SIZE * y], px, tint);
            }
        }
        if (spec.clothing() != null && !spec.clothing().isBlank()) {
            BufferedImage clothing = assets.image(spec.clothing());
            if (!layer(clothing)) return Optional.empty();
            applyHead(head, hat, clothing, WHITE);
        }
        for (String id : spec.hair()) {
            BufferedImage hair = assets.image(id);
            if (!layer(hair)) return Optional.empty();
            applyHead(head, hat, hair, spec.hairTint());
            // Some bundled hairstyles have untinted extra overlays. Their absence is normal.
            String overlayId = id.substring(0, id.length() - 4) + "_overlay.png";
            BufferedImage overlay = assets.image(overlayId);
            if (overlay != null) {
                if (!layer(overlay)) return Optional.empty();
                applyHead(head, hat, overlay, WHITE);
            }
        }
        byte[] rgb = new byte[FACE_SIZE * FACE_SIZE * 3];
        for (int i = 0; i < head.length; i++) {
            int value = over(head[i], hat[i], WHITE);
            // The base MCA head is opaque. Reject invisible or partial bases rather than
            // filling unknown portions with fabricated skin.
            if (value >>> 24 != 255) return Optional.empty();
            rgb[i * 3] = (byte)(value >>> 16);
            rgb[i * 3 + 1] = (byte)(value >>> 8);
            rgb[i * 3 + 2] = (byte)value;
        }
        return Optional.of(HexFormat.of().formatHex(rgb));
    }

    private static boolean layer(BufferedImage image) {
        return image != null && image.getWidth() == 64 && image.getHeight() == 64;
    }

    private static void applyHead(int[] head, int[] hat, BufferedImage layer, int tint) {
        for (int y = 0; y < FACE_SIZE; y++) {
            for (int x = 0; x < FACE_SIZE; x++) {
                int i = x + y * FACE_SIZE;
                int u = layer.getRGB(x + 8, y + 8);
                int v = layer.getRGB(x + 40, y + 8);
                head[i] = over(head[i], u, tint);
                hat[i] = over(hat[i], v, tint);
            }
        }
    }

    private static int faceMidpoint(BufferedImage face) {
        int lo = 64, hi = -1;
        for (int y = 0; y < 64; y++) for (int x = 0; x < 64; x++)
            if ((face.getRGB(x, y) >>> 24) != 0) { lo = Math.min(lo, x); hi = Math.max(hi, x); }
        return hi < lo ? -1 : lo + (hi - lo + 1) / 2;
    }

    private static int over(int previous, int pixel, int tint) {
        int alpha = (pixel >>> 24) * (tint >>> 24) / 255;
        if (alpha == 0) return previous;
        int backAlpha = previous >>> 24;
        int retained = backAlpha * (255 - alpha);
        int oa = alpha + retained / 255;
        if (oa == 0) return 0;
        int output = oa << 24;
        for (int shift : new int[]{16, 8, 0}) {
            int front = ((pixel >>> shift) & 255) * ((tint >>> shift) & 255) / 255;
            int back = (previous >>> shift) & 255;
            int channel = (front * alpha + back * retained / 255) / oa;
            output |= channel << shift;
        }
        return output;
    }
}
