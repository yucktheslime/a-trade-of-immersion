package dev.yucktheslime.tradeofimmersion.scene.bedrock;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * Bone hierarchy of one Bedrock geometry (parents, pivots, bind-pose rotations), used to evaluate an animation
 * exactly the way Bedrock does: every bone is {@code T(animPos) * T(pivot) * R(bind + anim) * T(-pivot)} in its
 * parent's space, and animation rotations are added to the bind-pose rotation.
 *
 * <p>All matrices here are in Bedrock model space in <b>blocks</b> (16 units = 1 block), Y up.
 */
public final class BedrockRig {
    public static final class Bone {
        public final String name;
        public final String parent;
        public final float[] pivot;
        public final float[] rotation;

        Bone(String name, String parent, float[] pivot, float[] rotation) {
            this.name = name;
            this.parent = parent;
            this.pivot = pivot;
            this.rotation = rotation;
        }
    }

    private final Map<String, Bone> bones = new HashMap<>();

    public static BedrockRig fromGeometry(JsonObject geometry) {
        BedrockRig rig = new BedrockRig();
        if (geometry == null || !geometry.has("bones") || !geometry.get("bones").isJsonArray()) return rig;
        for (JsonElement e : geometry.getAsJsonArray("bones")) {
            if (!e.isJsonObject()) continue;
            JsonObject b = e.getAsJsonObject();
            if (!b.has("name")) continue;
            String name = b.get("name").getAsString();
            String parent = b.has("parent") && b.get("parent").isJsonPrimitive() ? b.get("parent").getAsString() : null;
            rig.bones.put(name, new Bone(name, parent, vec(b.get("pivot")), vec(b.get("rotation"))));
        }
        return rig;
    }

    private static float[] vec(JsonElement e) {
        if (e == null || !e.isJsonArray() || e.getAsJsonArray().size() < 3) return new float[3];
        try {
            return new float[]{e.getAsJsonArray().get(0).getAsFloat(), e.getAsJsonArray().get(1).getAsFloat(),
                    e.getAsJsonArray().get(2).getAsFloat()};
        } catch (Exception ex) {
            return new float[3];
        }
    }

    public boolean isEmpty() {
        return bones.isEmpty();
    }

    public boolean has(String bone) {
        return bones.containsKey(bone);
    }

    public Bone bone(String name) {
        return bones.get(name);
    }

    public Set<String> names() {
        return bones.keySet();
    }

    /** Bind-pose rotation of a bone (degrees), or zeros. */
    public float[] bindRotation(String name) {
        Bone b = bones.get(name);
        return b == null ? new float[3] : b.rotation.clone();
    }

    /**
     * Transform of {@code bone} relative to the space of {@code stopAt} (exclusive), i.e. the product of the local
     * transforms of {@code bone} and its ancestors up to but excluding {@code stopAt}. With {@code stopAt == null}
     * the result is in entity model space. Unknown bones are identity.
     */
    public Matrix4f transform(String bone, String stopAt, Map<String, BedrockAnimation.BonePose> pose) {
        Matrix4f m = new Matrix4f();
        String cur = bone;
        Set<String> seen = new HashSet<>();
        while (cur != null && !cur.equals(stopAt) && seen.add(cur)) {
            Bone b = bones.get(cur);
            if (b == null) break;
            Matrix4f local = local(b, pose == null ? null : pose.get(cur));
            local.mul(m);
            m = local;
            cur = b.parent;
        }
        return m;
    }

    /** Local transform of one bone: {@code T(animPos) * T(pivot) * Rz * Ry * Rx * T(-pivot)}. */
    public static Matrix4f local(Bone b, BedrockAnimation.BonePose p) {
        float[] rot = b.rotation.clone();
        float[] pos = new float[3];
        if (p != null) {
            for (int i = 0; i < 3; i++) {
                rot[i] += p.rotation[i];
                pos[i] = p.position[i];
            }
        }
        Matrix4f m = new Matrix4f();
        m.translate(pos[0] / 16f, pos[1] / 16f, pos[2] / 16f);
        m.translate(b.pivot[0] / 16f, b.pivot[1] / 16f, b.pivot[2] / 16f);
        m.rotate(new Quaternionf().rotationZYX((float) Math.toRadians(rot[2]), (float) Math.toRadians(rot[1]),
                (float) Math.toRadians(rot[0])));
        m.translate(-b.pivot[0] / 16f, -b.pivot[1] / 16f, -b.pivot[2] / 16f);
        return m;
    }

    /** Applies a Bedrock-space matrix to a Bedrock point given in pixels; result in pixels. */
    public static float[] applyPx(Matrix4f m, float[] p) {
        Vector3f v = new Vector3f(p[0] / 16f, p[1] / 16f, p[2] / 16f);
        m.transformPosition(v);
        return new float[]{v.x * 16f, v.y * 16f, v.z * 16f};
    }
}
