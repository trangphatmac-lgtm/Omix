package cn.omix.event.impl;

import cn.omix.event.base.Event;
import lombok.Getter;
import lombok.Setter;

@Getter
@Setter
public class MotionEvent extends Event.StateEvent {
    private double x;
    private double y;
    private double z;
    private float yaw;
    private float pitch;
    private boolean onGround;
    private boolean horizontalCollision;
    // Keep rotation and ground updates without advancing the last reported coordinates.
    private boolean positionOmitted;

    public MotionEvent(double x, double y, double z, float yaw, float pitch, boolean onGround, boolean horizontalCollision) {
        this.x = x;
        this.y = y;
        this.z = z;
        this.yaw = yaw;
        this.pitch = pitch;
        this.onGround = onGround;
        this.horizontalCollision = horizontalCollision;
    }
}
