package cn.omix.module.impl.combat.aura;

/** Unwrapped mouse coordinates. In particular pitch must stay unbounded until after Bezier evaluation. */
record Plane(double x, double y) {
    static final Plane ZERO = new Plane(0, 0);
    Plane add(Plane p) { return new Plane(x + p.x, y + p.y); }
    Plane subtract(Plane p) { return new Plane(x - p.x, y - p.y); }
    Plane times(double t) { return new Plane(x * t, y * t); }
    Plane blend(Plane p, double t) { return new Plane(AimFrame.lerp(x, p.x, t), AimFrame.lerp(y, p.y, t)); }
    double length() { return Math.sqrt(x * x + y * y); }
    Plane normal() {
        // The original uses (1/x, -1/y), with positive unit axes for zero components.
        if (x == 0 && y == 0) return ZERO;
        if (x == 0) return new Plane(1, 0);
        if (y == 0) return new Plane(0, 1);
        Plane p = new Plane(1 / x, -1 / y);
        return p.times(1 / p.length());
    }
    AimFrame.Angle angle() { return new AimFrame.Angle(AimFrame.wrap(x), y); }
}
