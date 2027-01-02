package cn.omix.module.impl.combat.aura;

import net.minecraft.util.math.Vec3d;

import java.util.List;

/** Augustus' 20 Hz constant-acceleration / constant-turn-rate position filter. */
final class HybridKalman {
    private static final double DT = .05;

    private final Filter linear = new Filter(3, .2, .05, .01, .2, .05, .01);
    private final Filter turn = new Filter(1, 0, 0, .8, .3, .2);

    private HybridKalman(double x, double z, double dx, double dz) {
        linear.state[0] = turn.state[0] = x;
        linear.state[3] = turn.state[1] = z;
        linear.state[1] = dx;
        linear.state[4] = dz;
        turn.state[2] = Math.sqrt(dx * dx + dz * dz);
        turn.state[3] = Math.atan2(dz, dx);
        for (int i : new int[]{0, 3}) {
            linear.jacobian[i][i + 1] = linear.jacobian[i + 1][i + 2] = DT;
            linear.jacobian[i][i + 2] = .5 * DT * DT;
        }
        turn.jacobian[3][4] = DT;
    }

    /** Positions in chronological order through the selected reaction tick, never through a later observation. */
    static Vec3d velocity(List<Vec3d> history, Vec3d fallback) {
        if (history.size() < 2) return fallback;
        Vec3d first = history.getFirst(), last = history.getLast();
        double duration = (history.size() - 1) / 20.0;
        HybridKalman horizontal = new HybridKalman(first.x, first.z, (last.x - first.x) / duration, (last.z - first.z) / duration);
        HybridKalman vertical = new HybridKalman(first.y, 0, (last.y - first.y) / duration, 0);
        double x = 0, y = 0, z = 0, dx = 0, dy = 0, dz = 0, prevY = first.y;
        boolean jump = false;
        for (Vec3d p : history) {
            jump |= p.y - prevY > .8;
            prevY = p.y;
            horizontal.advance(p.x, p.z);
            if (!jump) vertical.advance(p.y, 0);
            double nextX = horizontal.prediction(false), nextZ = horizontal.prediction(true);
            double nextY = vertical.prediction(false);
            dx = nextX - x;
            dz = nextZ - z;
            dy = nextY - y;
            x = nextX;
            z = nextZ;
            y = nextY;
        }
        return new Vec3d(dx, jump ? 0 : Math.clamp(dy, -1, 1), dz);
    }

    private double prediction(boolean second) {
        double weight = 1 / (1 + Math.exp(-8.2 * (Math.abs(turn.state[4]) - 2.4)));
        return (1 - weight) * linear.state[second ? 3 : 0] + weight * turn.state[second ? 1 : 0];
    }

    private void advance(double x, double z) {
        linear.update(x, z);
        for (int i = 0; i <= 3; i += 3) {
            linear.state[i] += DT * linear.state[i + 1] + .5 * DT * DT * linear.state[i + 2];
            linear.state[i + 1] += DT * linear.state[i + 2];
        }
        linear.predictCovariance();

        turn.update(x, z);
        double[] s = turn.state;
        double[] a = turn.jacobian[0], b = turn.jacobian[1];
        double speed = s[2], theta = s[3], w = s[4];
        double sin = Math.sin(theta), cos = Math.cos(theta);
        s[3] += w * DT;
        if (Math.abs(w) > .001) {
            double ds = Math.sin(s[3]) - sin, dc = Math.cos(s[3]) - cos;
            s[0] += speed / w * ds;
            s[1] -= speed / w * dc;
            a[2] = ds / w;
            a[3] = speed / w * dc;
            a[4] = -speed / (w * w) * ds + speed / w * DT * Math.cos(s[3]);
            b[2] = -dc / w;
            b[3] = speed / w * ds;
            b[4] = speed / (w * w) * dc + speed / w * DT * Math.sin(s[3]);
        } else {
            s[0] += speed * DT * cos;
            s[1] += speed * DT * sin;
            a[2] = DT * cos;
            a[3] = -speed * DT * sin;
            a[4] = b[4] = 0;
            b[2] = DT * sin;
            b[3] = speed * DT * cos;
        }
        turn.predictCovariance();
    }

    /** H picks coordinates 0 and 'second'. Reuse buffers for all 23 measurements. */
    private static final class Filter {
        final int second, size;
        final double[] state, process;
        final double[][] jacobian, p, work;

        Filter(int second, double... process) {
            this.second = second;
            this.process = process;
            size = process.length;
            state = new double[size];
            jacobian = new double[size][size];
            p = new double[size][size];
            work = new double[size][size];
            for (int i = 0; i < size; i++) jacobian[i][i] = p[i][i] = 1;
        }

        void update(double x, double z) {
            double a = p[0][0] + 1, b = p[0][second], c = p[second][0], d = p[second][second] + 1;
            double inv = 1 / (a * d - b * c);
            double dx = x - state[0], dz = z - state[second];
            for (int i = 0; i < size; i++) {
                double kx = (p[i][0] * d - p[i][second] * c) * inv;
                double kz = (p[i][second] * a - p[i][0] * b) * inv;
                state[i] += kx * dx + kz * dz;
                for (int j = 0; j < size; j++) work[i][j] = p[i][j] - kx * p[0][j] - kz * p[second][j];
            }
        }

        void predictCovariance() {
            // P = F (I - KH) P F' + Q
            for (int i = 0; i < size; i++) {
                for (int j = 0; j < size; j++) {
                    double v = 0;
                    for (int k = 0; k < size; k++) v += work[i][k] * jacobian[j][k];
                    p[i][j] = v;
                }
            }
            for (int j = 0; j < size; j++) {
                for (int i = 0; i < size; i++) {
                    double v = 0;
                    for (int k = 0; k < size; k++) v += jacobian[i][k] * p[k][j];
                    work[i][j] = v;
                }
                for (int i = 0; i < size; i++) p[i][j] = work[i][j];
                p[j][j] += process[j];
            }
        }
    }
}
