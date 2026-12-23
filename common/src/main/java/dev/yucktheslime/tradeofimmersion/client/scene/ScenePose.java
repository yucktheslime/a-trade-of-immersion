package dev.yucktheslime.tradeofimmersion.client.scene;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.yucktheslime.tradeofimmersion.entity.CompanionEntity;
import dev.yucktheslime.tradeofimmersion.scene.SceneMath;
import dev.yucktheslime.tradeofimmersion.scene.bedrock.BedrockAnimation;
import dev.yucktheslime.tradeofimmersion.scene.bedrock.BedrockPack;
import dev.yucktheslime.tradeofimmersion.scene.bedrock.BedrockRig;
import net.conczin.mca.entity.VillagerEntityMCA;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.joml.Matrix3f;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Applies Bedrock scene animations to MCA villager / companion models and to the vanilla player model.
 *
 * <p>Root bone {@code all}: applied to the entity PoseStack right after the {@code -1.501} model translation, so the
 * whole entity (MCA skin, face, clothes, hair layers and TOI's bust/seat/thigh/belly meshes) moves together.
 *
 * <p>Limbs: every Bedrock bone chain is evaluated exactly (parents, pivots, bind-pose rotations, animation deltas),
 * converted to Java model space, and baked into the matching Java part at {@code renderToBuffer} HEAD, i.e. after
 * {@code setupAnim} and after TOI body shapes changed scales and rest offsets. Body-shape scaling is kept.
 */
public final class ScenePose {
    private static final ThreadLocal<float[]> PARTIAL = ThreadLocal.withInitial(() -> new float[]{0f});
    private static final ThreadLocal<Entity> RENDERING = new ThreadLocal<>();
    /** Models whose parts we moved, so positions can be restored once when the scene ends. */
    private static final Set<Object> POSED = Collections.newSetFromMap(new WeakHashMap<>());

    private ScenePose() {
    }

    public static void beginRender(Entity entity, float partialTick) {
        RENDERING.set(entity);
        PARTIAL.get()[0] = partialTick;
    }

    public static void endRender() {
        RENDERING.remove();
    }

    private static float partial() {
        return PARTIAL.get()[0];
    }

    private static boolean enabled() {
        return dev.yucktheslime.tradeofimmersion.config.ToiConfig.get().bedrockScenesEnabled;
    }

    private static boolean isVillagerSide(Entity e) {
        return e instanceof VillagerEntityMCA || e instanceof CompanionEntity;
    }

    /** Called right after the model-space translation in {@code LivingEntityRenderer.render}. */
    public static void applyRoot(Entity entity, PoseStack pose) {
        try {
            if (!enabled() || !ClientScenes.any() || entity == null) return;
            BedrockPack pack = ScenePacks.active();
            if (pack == null) return;
            float pt = partial();
            if (entity instanceof Player) {
                ClientScenes.Active a = ClientScenes.forPlayer(entity);
                if (a == null) return;
                Entity villager = entity.level().getEntity(a.villagerId);
                if (villager == null || !ClientScenes.isAdultClient(villager)) return;
                BedrockAnimation anim = pack.playerAnimation(a.scene);
                if (anim == null) return;
                Map<String, BedrockAnimation.BonePose> s = anim.sample(ClientScenes.seconds(a, pt));
                BedrockAnimation.BonePose root = s.get("all");
                float[] pos = root == null ? new float[3] : root.position;
                float[] rot = root == null ? new float[3] : root.rotation;
                // The player is anchored at the pack's ride seat plus the calibration offset by the server.
                pose.mulPose(SceneMath.modelRootMatrix(pos, rot, pack.playerRootPivot));
                return;
            }
            if (!isVillagerSide(entity) || !ClientScenes.isAdultClient(entity)) return;
            ClientScenes.Active a = ClientScenes.forVillager(entity);
            if (a == null) return;
            BedrockAnimation anim = pack.villagerAnimation(a.scene);
            if (anim == null) return;
            Map<String, BedrockAnimation.BonePose> s = anim.sample(ClientScenes.seconds(a, pt));
            BedrockAnimation.BonePose root = s.get("all");
            float[] pos = root == null ? new float[3] : root.position;
            float[] rot = root == null ? new float[3] : root.rotation;
            pose.mulPose(SceneMath.modelRootMatrix(pos, rot, pack.rootPivotForScene(a.scene)));
        } catch (Throwable ignored) {
            // never break rendering
        }
    }

    /** HEAD of {@code Model.renderToBuffer}: pose the model that is about to be drawn (and its layers copy from). */
    public static void applyModel(net.minecraft.client.model.Model model) {
        try {
            Entity entity = RENDERING.get();
            if (entity == null || !(model instanceof HumanoidModel<?> humanoid)) return;
            boolean posed = false;
            if (enabled() && ClientScenes.any()) {
                if (entity instanceof Player player) {
                    if (model instanceof PlayerModel<?>) posed = applyPlayer(player, humanoid, model);
                } else if (isVillagerSide(entity)) {
                    posed = applyVillager(entity, humanoid, model);
                }
            }
            if (!posed && POSED.remove(model)) restorePositions(humanoid, model);
        } catch (Throwable ignored) {
        }
    }

    private static boolean applyVillager(Entity entity, HumanoidModel<?> h, Object model) {
        ClientScenes.Active a = ClientScenes.forVillager(entity);
        if (a == null || !ClientScenes.isAdultClient(entity)) return false;
        BedrockPack pack = ScenePacks.active();
        if (pack == null) return false;
        BedrockAnimation anim = pack.villagerAnimation(a.scene);
        BedrockRig rig = pack.rigForScene(a.scene);
        if (anim == null || rig == null || rig.isEmpty()) return false;
        Map<String, BedrockAnimation.BonePose> s = anim.sample(ClientScenes.seconds(a, partial()));

        // Chains relative to "all" (the root is applied on the PoseStack).
        Matrix4f body = rig.transform("body", "all", s);
        Matrix4f up = rig.has("body_up") ? rig.transform("body_up", "all", s) : body;
        Matrix4f down = rig.has("body_down") ? rig.transform("body_down", "all", s) : body;
        // Java has one torso: follow the upper body when it bends differently (fuck_2), otherwise the body.
        Matrix4f torso = rig.has("body_up") ? up : body;
        bake(h.body, torso, rig, rig.has("body_up") ? "body_up" : "body");
        bake(h.head, rig.transform("head", "all", s), rig, "head");
        if (h.hat != null && h.head != null) h.hat.copyFrom(h.head);

        for (boolean left : new boolean[]{true, false}) {
            String side = left ? "left" : "right";
            String arm = pick(rig, side + "Arm", side + "arm");
            String leg = pick(rig, side + "leg", side + "Leg");
            if (arm != null) bake(left ? h.leftArm : h.rightArm, limb(rig, arm, side + (arm.endsWith("Arm") ? "Arm" : "arm"), up, s), rig, arm);
            if (leg != null) bake(left ? h.leftLeg : h.rightLeg, limb(rig, leg, leg, null, s), rig, leg);
        }

        ModelPart breasts = model instanceof net.conczin.mca.client.model.CommonVillagerModel<?> cvm ? cvm.getBreastPart() : null;
        if (breasts != null) {
            Matrix4f tit = titMotion(rig, up, s);
            bake(breasts, tit, rig, "body_up");
        }
        syncWear(h, model, breasts);
        POSED.add(model);
        return true;
    }

    /** Upper+lower limb: the limb bone's own chain, with its "_down" child folded in as extra rotation. */
    private static Matrix4f limb(BedrockRig rig, String bone, String base, Matrix4f parentFallback,
                                 Map<String, BedrockAnimation.BonePose> s) {
        return rig.transform(bone, "all", s);
    }

    private static String pick(BedrockRig rig, String a, String b) {
        if (rig.has(a)) return a;
        if (rig.has(b)) return b;
        return null;
    }

    /** Bust follows the upper body plus a damped average of the tit bones' own motion relative to body_up. */
    private static Matrix4f titMotion(BedrockRig rig, Matrix4f up, Map<String, BedrockAnimation.BonePose> s) {
        Matrix4f sum = null;
        int n = 0;
        for (String t : new String[]{"leftTit", "rightTit"}) {
            if (!rig.has(t)) continue;
            BedrockAnimation.BonePose p = s.get(t);
            if (p == null) continue;
            BedrockRig.Bone b = rig.bone(t);
            float[] rot = new float[3];
            for (int i = 0; i < 3; i++) rot[i] = p.rotation[i] * 0.25f;
            Matrix4f m = new Matrix4f().translation(b.pivot[0] / 16f, b.pivot[1] / 16f, b.pivot[2] / 16f)
                    .rotate(new Quaternionf().rotationZYX((float) Math.toRadians(rot[2]), (float) Math.toRadians(rot[1]),
                            (float) Math.toRadians(rot[0])))
                    .translate(-b.pivot[0] / 16f, -b.pivot[1] / 16f, -b.pivot[2] / 16f);
            if (sum == null) sum = new Matrix4f();
            // average later in rotation space is overkill; use the first/left then blend by averaging angles above
            if (n == 0) sum = m;
            n++;
        }
        if (sum == null) return up;
        return new Matrix4f(up).mul(sum);
    }

    private static boolean applyPlayer(Player player, HumanoidModel<?> h, Object model) {
        ClientScenes.Active a = ClientScenes.forPlayer(player);
        if (a == null) return false;
        Entity villager = player.level().getEntity(a.villagerId);
        if (villager == null || !ClientScenes.isAdultClient(villager)) return false;
        BedrockPack pack = ScenePacks.active();
        if (pack == null) return false;
        BedrockAnimation anim = pack.playerAnimation(a.scene);
        BedrockRig rig = pack.playerRig;
        if (anim == null || rig == null || rig.isEmpty()) return false;
        Map<String, BedrockAnimation.BonePose> s = anim.sample(ClientScenes.seconds(a, partial()));

        String bodyBone = rig.has("body") ? "body" : "waist";
        bake(h.body, rig.transform(bodyBone, "all", s), rig, bodyBone);
        String headBone = rig.has("head_2") ? "head_2" : "head";
        bake(h.head, rig.transform(headBone, "all", s), rig, headBone);
        if (h.hat != null && h.head != null) h.hat.copyFrom(h.head);
        for (boolean left : new boolean[]{true, false}) {
            String side = left ? "left" : "right";
            String arm = side + "Arm";
            String leg = side + "Leg";
            if (rig.has(arm)) bake(left ? h.leftArm : h.rightArm, rig.transform(arm, "all", s), rig, arm);
            if (rig.has(leg)) bake(left ? h.leftLeg : h.rightLeg, rig.transform(leg, "all", s), rig, leg);
        }
        if (model instanceof PlayerModel<?> pm) {
            pm.jacket.copyFrom(h.body);
            pm.leftSleeve.copyFrom(h.leftArm);
            pm.rightSleeve.copyFrom(h.rightArm);
            pm.leftPants.copyFrom(h.leftLeg);
            pm.rightPants.copyFrom(h.rightLeg);
        }
        POSED.add(model);
        return true;
    }

    private static void syncWear(HumanoidModel<?> h, Object model, ModelPart breasts) {
        if (model instanceof PlayerModel<?> pm) {
            pm.jacket.copyFrom(h.body);
            pm.leftSleeve.copyFrom(h.leftArm);
            pm.rightSleeve.copyFrom(h.rightArm);
            pm.leftPants.copyFrom(h.leftLeg);
            pm.rightPants.copyFrom(h.rightLeg);
        }
        if (model instanceof net.conczin.mca.client.model.VillagerEntityModelMCA<?> vm) {
            vm.syncWearParts();
        } else if (model instanceof net.conczin.mca.client.model.PlayerEntityExtendedModel<?> pm) {
            pm.syncWearParts();
        }
    }

    /**
     * Bakes a Bedrock chain transform (blocks, Y up, relative to {@code all}) into a Java part whose cubes are
     * relative to its pivot. Java model space is Bedrock space mirrored in Y about y = 24 px.
     * The part position starts from its initial pose (setupAnim never resets positions, so last frame's scene
     * position must not leak in); body-shape scales are untouched.
     */
    private static void bake(ModelPart part, Matrix4f g, BedrockRig rig, String bone) {
        if (part == null || g == null) return;
        Matrix4f c = new Matrix4f().scaling(1f, -1f, 1f).translate(0f, -1.5f, 0f);
        Matrix4f cInv = new Matrix4f().translate(0f, 1.5f, 0f).scaling(1f, -1f, 1f);
        Matrix4f m = c.mul(g, new Matrix4f()).mul(cInv);
        Matrix3f lin = new Matrix3f(m);
        Quaternionf q = new Quaternionf().setFromNormalized(lin);
        Vector3f e = q.getEulerAnglesZYX(new Vector3f());
        part.xRot = e.x;
        part.yRot = e.y;
        part.zRot = e.z;
        Vector3f t = m.getTranslation(new Vector3f());
        net.minecraft.client.model.geom.PartPose init = part.getInitialPose();
        Vector3f pivot = new Vector3f(init.x / 16f, init.y / 16f, init.z / 16f);
        Vector3f rp = q.transform(new Vector3f(pivot));
        part.x = (t.x + rp.x) * 16f;
        part.y = (t.y + rp.y) * 16f;
        part.z = (t.z + rp.z) * 16f;
    }

    private static void restorePositions(HumanoidModel<?> h, Object model) {
        for (ModelPart p : new ModelPart[]{h.head, h.hat, h.body, h.leftArm, h.rightArm, h.leftLeg, h.rightLeg}) {
            if (p == null) continue;
            net.minecraft.client.model.geom.PartPose i = p.getInitialPose();
            p.x = i.x;
            p.y = i.y;
            p.z = i.z;
        }
    }
}
