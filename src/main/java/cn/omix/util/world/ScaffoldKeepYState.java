package cn.omix.util.world;

/**
 * Tracks the locked block Y coordinate for Scaffold's KeepY option.
 * While active (KeepY enabled and neither jump nor sneak is pressed), all
 * placements are constrained to the same block Y coordinate. Pressing jump or
 * sneak temporarily disables the constraint and allows the locked Y to adapt
 * to newly placed blocks or a new landing height.
 */
public final class ScaffoldKeepYState {
    private boolean active;
    private Integer lockedY;
    private boolean placedAtLockedY;
    private boolean resyncOnGround;

    public boolean update(boolean enabled, boolean jumpPressed, boolean sneakPressed,
                          boolean onGround, double playerY) {
        if (!enabled) {
            reset();
            return false;
        }

        int groundBlockY = floorBlockY(playerY - 1.0);
        if (jumpPressed || sneakPressed) {
            active = false;
            if (onGround) {
                lockedY = groundBlockY;
                placedAtLockedY = false;
                resyncOnGround = false;
            } else {
                resyncOnGround = true;
            }
            return false;
        }

        active = true;
        if (lockedY == null) {
            if (onGround) {
                lockedY = groundBlockY;
            }
        } else if (onGround && (!placedAtLockedY || resyncOnGround)) {
            lockedY = groundBlockY;
            placedAtLockedY = false;
            resyncOnGround = false;
        }
        return true;
    }

    public boolean isActive() {
        return active;
    }

    public int getTargetY(double playerY) {
        return lockedY != null ? lockedY : floorBlockY(playerY - 1.0);
    }

    public boolean allowsPlacementY(int placedBlockY) {
        return !active || lockedY == null || placedBlockY == lockedY;
    }

    public void onBlockPlaced(boolean enabled, int placedBlockY) {
        if (!enabled) {
            reset();
            return;
        }
        if (!active || lockedY == null || !placedAtLockedY) {
            lockedY = placedBlockY;
            placedAtLockedY = true;
        }
        resyncOnGround = false;
    }

    public void reset() {
        active = false;
        lockedY = null;
        placedAtLockedY = false;
        resyncOnGround = false;
    }

    private static int floorBlockY(double y) {
        return (int) Math.floor(y);
    }
}
