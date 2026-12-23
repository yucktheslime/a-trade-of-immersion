package dev.yucktheslime.tradeofimmersion.scene;

import org.joml.Matrix4f;
import org.joml.Quaternionf;
import org.joml.Vector3f;

/**
 * Bedrock -&gt; Java conversion for scene alignment.
 *
 * <p>Bedrock model space: 16 units = 1 block, +Y up, +X to the model's left, -Z forward. A bone animation is
 * {@code T(animPosition) * T(pivot) * Rz * Ry * Rx * T(-pivot)} (position is applied in the parent space,
 * not rotated by the bone's own rotation).
 *
 * <p>Java {@code LivingEntityRenderer.render} does, in order: entity scale, {@code setupRotations}
 * ({@code YP(180 - bodyRot)}), {@code scale(-1, -1, 1)}, renderer {@code scale()} (0.9375 for players, MCA's
 * width/height for villagers), {@code translate(0, -1.501, 0)}. Model space in Java is Y down, so a Bedrock
 * point {@code (x, y, z)} is Java model {@code (x, 24 - y, z)}.
 *
 * <p>A root transform inserted at the end of {@code setupRotations} (before the flip) therefore lives in a
 * space that is mirrored in X relative to Bedrock: Bedrock offsets {@code (x, y, z)} become {@code (-x, y, z)},
 * and rotations become {@code (+rx, -ry, -rz)} with the same Z-Y-X composition.
 */
public final class SceneMath {
    private SceneMath() {
    }

    /** Root transform for the end of {@code setupRotations}; {@code pos} in pixels, {@code rot} in degrees. */
    public static Matrix4f rootMatrix(float[] pos, float[] rot, float[] pivot) {
        Matrix4f m = new Matrix4f();
        m.translate(-pos[0] / 16f, pos[1] / 16f, pos[2] / 16f);
        m.translate(-pivot[0] / 16f, pivot[1] / 16f, pivot[2] / 16f);
        m.rotate(new Quaternionf().rotationZYX((float) Math.toRadians(-rot[2]), (float) Math.toRadians(-rot[1]),
                (float) Math.toRadians(rot[0])));
        m.translate(pivot[0] / 16f, -pivot[1] / 16f, -pivot[2] / 16f);
        return m;
    }

    /**
     * Root transform for model space, inserted right after {@code translate(0, -1.501, 0)} in
     * {@code LivingEntityRenderer.render}. At that point vertices are in Java model space (blocks, Y down,
     * Bedrock {@code (x, y, z)} px = {@code (x, 24 - y, z) / 16}), before the renderer scale, the flip and the yaw,
     * so the Bedrock root transform is conjugated by the Y reflection: positions {@code (x, -y, z)}, rotations
     * {@code (-rx, +ry, -rz)}. Independent of the renderer scale (0.9375 for players).
     * {@code pos} and {@code pivot} in pixels, {@code rot} in degrees.
     */
    public static Matrix4f modelRootMatrix(float[] pos, float[] rot, float[] pivot) {
        float px = pivot[0] / 16f;
        float py = 1.5f - pivot[1] / 16f;
        float pz = pivot[2] / 16f;
        Matrix4f m = new Matrix4f();
        m.translate(pos[0] / 16f, -pos[1] / 16f, pos[2] / 16f);
        m.translate(px, py, pz);
        m.rotate(new Quaternionf().rotationZYX((float) Math.toRadians(-rot[2]), (float) Math.toRadians(rot[1]),
                (float) Math.toRadians(-rot[0])));
        m.translate(-px, -py, -pz);
        return m;
    }

    /**
     * Horizontal world offset (blocks) of a Bedrock-space offset given in <b>blocks</b> (+X = entity's left,
     * +Z = entity's back) for an entity whose body faces {@code bodyYaw}.
     */
    public static double[] bedrockToWorldHorizontal(double bx, double bz, float bodyYaw) {
        double b = Math.toRadians(bodyYaw);
        double cos = Math.cos(b);
        double sin = Math.sin(b);
        return new double[]{bx * cos + bz * sin, bx * sin - bz * cos};
    }

    /**
     * Converts a point given in the entity's Bedrock model space (pixels, Y up, origin at the feet) to the
     * entity-local render space at the end of {@code setupRotations} (blocks, before body yaw... after the
     * 180-bodyRot yaw has been applied the space is still entity-aligned).
     */
    public static Vector3f bedrockPointToPreFlip(float x, float y, float z) {
        return new Vector3f(-x / 16f, y / 16f, z / 16f);
    }

    /**
     * Horizontal offset (world blocks) of a point in the entity's Bedrock model space, for an entity whose body
     * faces {@code bodyYaw} degrees (Minecraft yaw: 0 = south/+Z, 90 = west/-X).
     * Pre-flip local (lx, lz) maps to world through {@code YP(180 - bodyYaw)}: world = (-lx cos b - lz sin b, ..., lx sin b - lz cos b).
     */
    public static double[] localToWorldHorizontal(float localX, float localZ, float bodyYaw) {
        double b = Math.toRadians(bodyYaw);
        double cos = Math.cos(b);
        double sin = Math.sin(b);
        return new double[]{-localX * cos - localZ * sin, localX * sin - localZ * cos};
    }

    /** Bedrock-space offset (pixels) after the root transform, in Bedrock model space (pixels, Y up). */
    public static float[] applyRootBedrock(float[] point, float[] pos, float[] rot, float[] pivot) {
        Vector3f v = new Vector3f(point[0] - pivot[0], point[1] - pivot[1], point[2] - pivot[2]);
        Quaternionf q = new Quaternionf().rotationZYX((float) Math.toRadians(rot[2]), (float) Math.toRadians(rot[1]),
                (float) Math.toRadians(rot[0]));
        q.transform(v);
        return new float[]{v.x + pivot[0] + pos[0], v.y + pivot[1] + pos[1], v.z + pivot[2] + pos[2]};
    }
}
