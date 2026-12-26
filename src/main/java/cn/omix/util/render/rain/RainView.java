package cn.omix.util.render.rain;

import net.minecraft.util.math.Vec3d;
import org.joml.Matrix4f;
import org.joml.Vector3f;

/** Separate the perspective and view transforms expected by the original SSR shaders. */
final class RainView {
    final Matrix4f viewProjection = new Matrix4f();
    final Matrix4f camera = new Matrix4f();
    float scaleX, scaleY, depthA, depthB;
    double eyeX, eyeY, eyeZ;

    boolean update(Matrix4f projection, Matrix4f view, Vec3d origin) {
        // 1.21.11 folds hurt tilt and view bobbing into projection. Its first two rows
        // carry the focal lengths, while clip W is still -view Z after those effects.
        scaleX = Vector3f.length(projection.m00(), projection.m10(), projection.m20());
        scaleY = Vector3f.length(projection.m01(), projection.m11(), projection.m21());
        if (scaleX == 0 || scaleY == 0 || Math.abs(projection.m23()) < 1e-6F) return false;
        depthA = -projection.m22() / projection.m23();
        depthB = projection.m32() + depthA * projection.m33();
        Matrix4f p = projection.mul(view, viewProjection);
        camera.set(
                p.m00() / scaleX, p.m01() / scaleY, -p.m03(), 0,
                p.m10() / scaleX, p.m11() / scaleY, -p.m13(), 0,
                p.m20() / scaleX, p.m21() / scaleY, -p.m23(), 0,
                p.m30() / scaleX, p.m31() / scaleY, -p.m33(), 1
        ).invertAffine();
        eyeX = origin.x + camera.m30();
        eyeY = origin.y + camera.m31();
        eyeZ = origin.z + camera.m32();
        return camera.isFinite() && Float.isFinite(depthA) && Float.isFinite(depthB);
    }
}
