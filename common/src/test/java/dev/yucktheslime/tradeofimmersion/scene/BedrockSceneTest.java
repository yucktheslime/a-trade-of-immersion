package dev.yucktheslime.tradeofimmersion.scene;

import dev.yucktheslime.tradeofimmersion.scene.bedrock.BedrockAnimation;
import dev.yucktheslime.tradeofimmersion.scene.bedrock.BedrockPack;
import dev.yucktheslime.tradeofimmersion.scene.bedrock.BedrockRig;
import dev.yucktheslime.tradeofimmersion.scene.bedrock.LenientJson;
import org.joml.Matrix4f;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import static org.junit.jupiter.api.Assertions.*;

/** Synthetic Bedrock pack fixtures written by the TOI authors (no third-party pack content). */
class BedrockSceneTest {

    static byte[] zip(Map<String, byte[]> files) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        try (ZipOutputStream z = new ZipOutputStream(bos)) {
            for (Map.Entry<String, byte[]> e : files.entrySet()) {
                z.putNextEntry(new ZipEntry(e.getKey()));
                z.write(e.getValue());
                z.closeEntry();
            }
        }
        return bos.toByteArray();
    }

    static byte[] b(String s) {
        return s.getBytes(StandardCharsets.UTF_8);
    }

    /** Builds a tiny synthetic pack: 2 villager scenes, 2 player scenes, nested rp/bp mcpacks. */
    static Map<String, byte[]> syntheticPack() throws Exception {
        Map<String, byte[]> rp = new LinkedHashMap<>();
        rp.put("animations/villager_girl.animation.json", b("""
                \uFEFF{
                  // comment
                  "format_version": "1.8.0",
                  "animations": {
                    "animation.villager_girl.fuck_1": {
                      "loop": true, "animation_length": 1.04,
                      "bones": {
                        "all": { "rotation": [-90, 0, 0], "position": [0, -3, -5] },
                        "head": { "rotation": { "0.0": [0, 0, 0], "0.52": [10, 0, 0], "1.04": [0, 0, 0] } },
                      },
                      "sound_effects": { "0.28": { "effect": "tap" } },
                      "particle_effects": { "0.2": { "effect": "heart", "locator": "heart" } },
                    },
                    "animation.villager_girl.fuck_2": {
                      "loop": true,
                      "bones": { "all": { "position": [0, 1, 2] } }
                    },
                  },
                }
                """));
        rp.put("animations/player_villager_girl.animation.json", b("""
                { "animations": {
                    "animation.player_villager_girl.fuck_1": { "loop": true, "bones": { "all": { "rotation": [0, 180, 0], "position": [0, -1, -11] } } },
                    "animation.player_villager_girl.fuck_2": { "loop": true, "bones": { "all": { "position": [0, 0, -5] } } }
                } }
                """));
        rp.put("entity/wohoo/test_girl_1.json", b("""
                { "minecraft:client_entity": { "description": { "identifier": "test:test_girl_1",
                  "geometry": { "default": "geometry.test_girl_nude" },
                  "animations": { "fuck": "animation.villager_girl.fuck_1" } } } }
                """));
        rp.put("entity/wohoo/test_girl_2.json", b("""
                { "minecraft:client_entity": { "description": { "identifier": "test:test_girl_2",
                  "geometry": { "default": "geometry.test_girl_nude" },
                  "animations": { "fuck": "animation.villager_girl.fuck_2" } } } }
                """));
        rp.put("entity/player_entity.json", b("""
                { "minecraft:client_entity": { "description": { "identifier": "minecraft:player",
                  "geometry": { "default": "geometry.humanoid.custom", "geom_1": "geometry.player_2" },
                  "scripts": { "scale": "0.9375" } } } }
                """));
        rp.put("models/entity/nude/test_girl_nude.json", b("""
                { "minecraft:geometry": [ { "description": { "identifier": "geometry.test_girl_nude" }, "bones": [
                  { "name": "all", "pivot": [0, 13, 0] },
                  { "name": "body", "parent": "all", "pivot": [0, 11, 0] },
                  { "name": "head", "parent": "body", "pivot": [0, 24, 0] },
                  { "name": "leftArm", "parent": "body", "pivot": [3.5, 21.5, 0.5], "rotation": [0, 0, -15] }
                ] } ] }
                """));
        rp.put("models/entity/player.json", b("""
                { "minecraft:geometry": [
                  { "description": { "identifier": "geometry.player_2" }, "bones": [
                    { "name": "all", "pivot": [0, 0, 0] },
                    { "name": "body", "parent": "all", "pivot": [0, 12, 0] },
                    { "name": "head_2", "parent": "body", "pivot": [0, 24, 0] } ] } ] }
                """));
        Map<String, byte[]> bp = new LinkedHashMap<>();
        bp.put("entities/wohoo/test_girl_1.json", b("""
                { "minecraft:entity": { "description": { "identifier": "test:test_girl_1" },
                  "component_groups": { "farmer": { "minecraft:type_family": { "family": ["farmer"] } } },
                  "components": { "minecraft:rideable": { "seats": [ { "position": [0.0, 0.4, 0.0] } ] } } } }
                """));
        bp.put("entities/wohoo/test_girl_2.json", b("""
                { "minecraft:entity": { "description": { "identifier": "test:test_girl_2" },
                  "component_groups": { "nitwit": { "minecraft:type_family": { "family": ["nitwit"] } } },
                  "components": { "minecraft:rideable": { "seats": [ { "position": [0.0, 0.4, 0.0] } ] } } } }
                """));
        Map<String, byte[]> outer = new LinkedHashMap<>();
        outer.put("Pack/RP.mcpack", zip(rp));
        outer.put("Pack/BP.mcpack", zip(bp));
        return outer;
    }

    @Test
    void lenientJsonHandlesBomCommentsAndTrailingCommas() {
        var e = LenientJson.parse(b("\uFEFF{ /* c */ \"a\": [1, 2,], // x\n \"s\": \"//not a comment\", }"));
        assertEquals(2, e.getAsJsonObject().getAsJsonArray("a").size());
        assertEquals("//not a comment", e.getAsJsonObject().get("s").getAsString());
    }

    @Test
    void loadsNestedMcpacks(@TempDir Path dir) throws Exception {
        Files.write(dir.resolve("synthetic.zip"), zip(syntheticPack()));
        List<String> warnings = new ArrayList<>();
        List<BedrockPack> packs = BedrockPack.loadAll(dir, warnings);
        assertEquals(1, packs.size(), warnings.toString());
        BedrockPack p = packs.get(0);
        assertEquals(List.of("fuck_1", "fuck_2"), p.villagerScenes());
        assertEquals(List.of("fuck_1", "fuck_2"), p.playerScenes());
        assertEquals("fuck_1", p.sceneForProfession("farmer"));
        assertEquals("fuck_2", p.sceneForProfession("nitwit"));
        assertArrayEquals(new float[]{0f, 0.4f, 0f}, p.seatForScene("fuck_1"));
        assertArrayEquals(new float[]{0f, 13f, 0f}, p.rootPivotForScene("fuck_1"));
        assertArrayEquals(new float[]{0f, 0f, 0f}, p.playerRootPivot);
        assertEquals(0.9375f, p.playerScale, 1e-6);
        assertTrue(p.playerRig.has("head_2"));
        assertTrue(p.rigForScene("fuck_1").has("leftArm"));
        BedrockAnimation a = p.villagerAnimation("fuck_1");
        assertEquals(1, a.sounds.size());
        assertEquals(1, a.particles.size());
        assertEquals(10f, a.sample(0.52f).get("head").rotation[0], 1e-4);
        assertEquals(5f, a.sample(0.26f).get("head").rotation[0], 1e-3);
    }

    @Test
    void missingFolderIsHarmless(@TempDir Path dir) {
        List<String> warnings = new ArrayList<>();
        assertTrue(BedrockPack.loadAll(dir.resolve("nope"), warnings).isEmpty());
    }

    /** Reference pipeline: Java LivingEntityRenderer vertex path with the root inserted after the -1.501 translate. */
    static double[] javaRender(double[] jm, Matrix4f root, double body, double rs) {
        Vector3f v = new Vector3f((float) jm[0], (float) jm[1], (float) jm[2]);
        root.transformPosition(v);
        v.y -= 1.501f;
        v.mul((float) rs);
        v.x = -v.x;
        v.y = -v.y;
        double t = Math.toRadians(180 - body);
        return new double[]{v.x * Math.cos(t) + v.z * Math.sin(t), v.y, -v.x * Math.sin(t) + v.z * Math.cos(t)};
    }

    static double[] bedrockRoot(double[] p, double[] pos, double[] rot, double[] piv) {
        Matrix4f m = new Matrix4f().translation((float) (piv[0] + pos[0]), (float) (piv[1] + pos[1]), (float) (piv[2] + pos[2]))
                .rotateZYX((float) Math.toRadians(rot[2]), (float) Math.toRadians(rot[1]), (float) Math.toRadians(rot[0]))
                .translate((float) -piv[0], (float) -piv[1], (float) -piv[2]);
        Vector3f v = m.transformPosition(new Vector3f((float) p[0], (float) p[1], (float) p[2]));
        return new double[]{v.x, v.y, v.z};
    }

    @Test
    void rootMatrixMatchesBedrockForAnyRendererScale() {
        java.util.Random r = new java.util.Random(7);
        for (int i = 0; i < 500; i++) {
            double[] pos = {r.nextDouble() * 40 - 20, r.nextDouble() * 40 - 20, r.nextDouble() * 40 - 20};
            double[] rot = {r.nextDouble() * 720 - 360, r.nextDouble() * 720 - 360, r.nextDouble() * 720 - 360};
            double[] piv = {0, r.nextBoolean() ? 13 : 0, 0};
            double[] p = {r.nextDouble() * 20 - 10, r.nextDouble() * 40, r.nextDouble() * 20 - 10};
            double body = r.nextDouble() * 360 - 180;
            double rs = r.nextBoolean() ? 1.0 : 0.9375;
            double[] pb = bedrockRoot(div(p), div(pos), rot, div(piv));
            double[] exp = javaRender(new double[]{pb[0], 1.5 - pb[1], pb[2]}, new Matrix4f(), body, rs);
            Matrix4f root = SceneMath.modelRootMatrix(f(pos), f(rot), f(piv));
            double[] got = javaRender(new double[]{p[0] / 16, 1.5 - p[1] / 16, p[2] / 16}, root, body, rs);
            for (int k = 0; k < 3; k++) assertEquals(exp[k], got[k], 1e-4);
        }
    }

    static double[] div(double[] a) {
        return new double[]{a[0] / 16, a[1] / 16, a[2] / 16};
    }

    static float[] f(double[] a) {
        return new float[]{(float) a[0], (float) a[1], (float) a[2]};
    }

    @Test
    void horizontalConversionPutsBedrockFrontInFront() {
        // yaw 0 faces south (+Z); Bedrock front is -Z, so a point in front ends up at +Z.
        double[] w = SceneMath.bedrockToWorldHorizontal(0, -1, 0);
        assertEquals(0, w[0], 1e-9);
        assertEquals(1, w[1], 1e-9);
        // yaw 90 faces west (-X)
        w = SceneMath.bedrockToWorldHorizontal(0, -1, 90);
        assertEquals(-1, w[0], 1e-9);
        assertEquals(0, w[1], 1e-9);
        // Bedrock +X is the entity's left; facing south, left is east (+X).
        w = SceneMath.bedrockToWorldHorizontal(1, 0, 0);
        assertEquals(1, w[0], 1e-9);
    }

    @Test
    void rigAppliesBindPoseAndParents() {
        var geo = LenientJson.parse(b("""
                { "bones": [ { "name": "all", "pivot": [0, 0, 0] },
                             { "name": "arm", "parent": "all", "pivot": [0, 0, 0], "rotation": [0, 0, 90] } ] }
                """)).getAsJsonObject();
        BedrockRig rig = BedrockRig.fromGeometry(geo);
        Matrix4f m = rig.transform("arm", "all", Map.of());
        float[] q = BedrockRig.applyPx(m, new float[]{1, 0, 0});
        assertEquals(0, q[0], 1e-4);
        assertEquals(1, q[1], 1e-4);
    }

    /** Real-pack check, only on machines where the user's pack is present (never committed). */
    @Test
    void realPackIfPresent() {
        Path real = Path.of("/workspace/mcpe-mob-girls/Girl Mob v.0.4.7.fix.zip");
        if (!Files.exists(real)) return;
        List<String> warnings = new ArrayList<>();
        List<BedrockPack> packs = BedrockPack.loadAll(real, warnings);
        assertFalse(packs.isEmpty(), warnings.toString());
        BedrockPack p = packs.get(0);
        assertEquals(14, p.villagerScenes().size());
        assertEquals(14, p.playerScenes().size());
        assertTrue(warnings.isEmpty(), warnings.toString());
        assertTrue(p.warnings.isEmpty(), p.warnings.toString());
        for (int i = 1; i <= 14; i++) {
            String s = "fuck_" + i;
            assertNotNull(p.villagerAnimation(s), s);
            assertNotNull(p.playerAnimation(s), s);
            assertArrayEquals(new float[]{0f, 0.4f, 0f}, p.seatForScene(s), s);
            assertArrayEquals(new float[]{0f, 13f, 0f}, p.rootPivotForScene(s), s);
            assertNotNull(p.rigForScene(s), s);
            assertTrue(p.rigForScene(s).has("all"), s);
        }
        assertEquals("fuck_1", p.sceneForProfession("farmer"));
        assertEquals("fuck_8", p.sceneForProfession("armorer"));
        assertEquals("fuck_14", p.sceneForProfession("nitwit"));
        assertEquals("fuck_13", p.sceneForProfession("mason"));
        assertTrue(p.playerRig.has("head_2"));
        assertEquals(15, p.entityScenes.size());
    }
}
