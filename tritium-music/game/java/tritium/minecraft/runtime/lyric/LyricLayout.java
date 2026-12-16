package tritium.minecraft.runtime.lyric;

import java.util.ArrayList;
import java.util.List;

/** Screen footprints for one frame. Different world depths can cover the same pixels. */
final class LyricLayout {
    private final WorldLyricScene.Camera camera;
    private final List<WorldLyricScene.Text> visible;
    private final double sinYaw, cosYaw, sinPitch, cosPitch;
    private final List<Bounds> occupied = new ArrayList<>();
    private int retained;

    LyricLayout(WorldLyricScene.Camera camera, List<WorldLyricScene.Text> visible) {
        this.camera = camera;
        this.visible = visible;
        double yaw = Math.toRadians(camera.yaw), pitch = Math.toRadians(camera.pitch);
        sinYaw = Math.sin(yaw);
        cosYaw = Math.cos(yaw);
        sinPitch = Math.sin(pitch);
        cosPitch = Math.cos(pitch);
    }

    void markRetained() {
        retained = occupied.size();
    }

    boolean reserve(double x, double y, double z, double yaw, double pitch,
                    double halfWidth, double above, double below, boolean replaceOld) {
        double yr = Math.toRadians(yaw), pr = Math.toRadians(pitch);
        double sin = Math.sin(yr), cos = Math.cos(yr);
        double upX = -sin * Math.sin(pr), upY = Math.cos(pr), upZ = cos * Math.sin(pr);
        double left = Double.POSITIVE_INFINITY, right = Double.NEGATIVE_INFINITY;
        double bottom = Double.POSITIVE_INFINITY, top = Double.NEGATIVE_INFINITY;
        for (int i = 0; i < 4; i++) {
            double dx = (i & 1) == 0 ? -halfWidth : halfWidth;
            double dy = (i & 2) == 0 ? -below : above;
            double rx = x - camera.x - cos * dx + upX * dy;
            double ry = y - camera.y + upY * dy;
            double rz = z - camera.z - sin * dx + upZ * dy;
            double horizontal = -sinYaw * rx + cosYaw * rz;
            double depth = horizontal * cosPitch - ry * sinPitch;
            if (depth <= .01) return false;
            // Project onto the unit view plane. FOV and aspect scale all bounds equally.
            double u = (-cosYaw * rx - sinYaw * rz) / depth;
            double v = (horizontal * sinPitch + ry * cosPitch) / depth;
            left = Math.min(left, u);
            right = Math.max(right, u);
            bottom = Math.min(bottom, v);
            top = Math.max(top, v);
        }
        // Check the current line first. Only a successful placement can displace old text.
        for (int i = occupied.size() - 1; i >= 0; i--) {
            Bounds other = occupied.get(i);
            if (left >= other.right || right <= other.left || bottom >= other.top || top <= other.bottom) continue;
            if (!replaceOld || i >= retained) return false;
            occupied.remove(i);
            visible.remove(i);
            retained--;
        }
        occupied.add(new Bounds(left, right, bottom, top));
        return true;
    }

    private record Bounds(double left, double right, double bottom, double top) {}
}
