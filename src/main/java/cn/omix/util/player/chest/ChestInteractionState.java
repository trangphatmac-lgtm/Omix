package cn.omix.util.player.chest;

/** Tracks the actual outgoing tick boundary, independently of local sprint state. */
public final class ChestInteractionState {
    private boolean sprintChanged;
    private boolean blockUsed;
    private boolean chestUsed;
    private boolean awaitingScreen;

    public void sprintChanged() {
        sprintChanged = true;
    }

    public void blockUsed() {
        blockUsed = true;
    }

    public boolean canUse() {
        return !sprintChanged && !blockUsed && !awaitingScreen;
    }

    public boolean beginUse() {
        if (!canUse()) return false;
        blockUsed = chestUsed = awaitingScreen = true;
        return true;
    }

    public boolean suppressOtherUse() {
        return chestUsed || awaitingScreen;
    }

    public boolean awaitingScreen() {
        return awaitingScreen;
    }

    public void finishUse() {
        awaitingScreen = false;
    }

    public void tickEnded() {
        sprintChanged = blockUsed = chestUsed = false;
    }

    public void reset() {
        tickEnded();
        finishUse();
    }

    /** Whether ChestArua should pause searching/interacting so player item use is not interrupted. */
    public static boolean shouldPauseForItemUse(
            boolean usingItem,
            boolean grimNoSlowActive,
            boolean useKeyPressed,
            boolean holdingUsableConsumable
    ) {
        return usingItem || grimNoSlowActive || (useKeyPressed && holdingUsableConsumable);
    }

    /** Whether a manual right-click should be yielded to vanilla item use instead of ChestArua. */
    public static boolean shouldYieldManualUse(
            boolean suppressOtherUse,
            boolean usingItem,
            boolean grimNoSlowActive,
            boolean holdingUsableConsumable
    ) {
        return !suppressOtherUse && (usingItem || grimNoSlowActive || holdingUsableConsumable);
    }

    /** Preserve full turns when entering or leaving a silent rotation. */
    public static float nearestYaw(float reference, float yaw) {
        float delta = (yaw - reference) % 360.0F;
        if (delta >= 180.0F) delta -= 360.0F;
        if (delta < -180.0F) delta += 360.0F;
        return reference + delta;
    }
}
