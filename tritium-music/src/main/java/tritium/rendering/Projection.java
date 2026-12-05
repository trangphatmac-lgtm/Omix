package tritium.rendering;

import org.lwjgl.opengl.GL11;

/** Fixed-function camera transforms for the desktop scenes that use a perspective camera. */
public final class Projection {
    private Projection() { }

    public static void perspective(float verticalFov, float aspect, float near, float far) {
        double top = near * Math.tan(Math.toRadians(verticalFov) / 2);
        double right = top * aspect;
        GL11.glFrustum(-right, right, -top, top, near, far);
    }

    public static void lookAt(float eyeX, float eyeY, float eyeZ,
                              float targetX, float targetY, float targetZ,
                              float upX, float upY, float upZ) {
        float fx = targetX - eyeX, fy = targetY - eyeY, fz = targetZ - eyeZ;
        float forwardLength = length(fx, fy, fz);
        if (forwardLength != 0) {
            fx /= forwardLength;
            fy /= forwardLength;
            fz /= forwardLength;
        }

        float sx = fy * upZ - fz * upY, sy = fz * upX - fx * upZ, sz = fx * upY - fy * upX;
        float sideLength = length(sx, sy, sz);
        if (sideLength != 0) {
            sx /= sideLength;
            sy /= sideLength;
            sz /= sideLength;
        }

        GL11.glMultMatrixf(new float[]{
                sx, sy * fz - sz * fy, -fx, 0,
                sy, sz * fx - sx * fz, -fy, 0,
                sz, sx * fy - sy * fx, -fz, 0,
                0, 0, 0, 1});
        GL11.glTranslatef(-eyeX, -eyeY, -eyeZ);
    }

    private static float length(float x, float y, float z) {
        return (float) Math.sqrt(x * x + y * y + z * z);
    }
}
