package cn.omix.util.move;

/** Tracks Rewound Speed auto-disable and timed re-enable state after a setback flag. */
public final class RewoundFlagDisableState {
    private long disabledAtMs = -1L;
    private boolean waitingReEnable;

    public void reset() {
        disabledAtMs = -1L;
        waitingReEnable = false;
    }

    public boolean isWaitingReEnable() {
        return waitingReEnable;
    }

    /**
     * Records a setback flag at {@code nowMs}. Returns true when auto-disable is enabled
     * ({@code disableDurationMs > 0}) and enters the re-enable wait window.
     */
    public boolean onFlag(long nowMs, long disableDurationMs) {
        if (disableDurationMs <= 0L) {
            return false;
        }
        disabledAtMs = nowMs;
        waitingReEnable = true;
        return true;
    }

    /**
     * Returns true once {@code disableDurationMs} has elapsed since the flag disable and clears the wait.
     * If the setting is turned off ({@code disableDurationMs <= 0}) while waiting, cancels the wait.
     */
    public boolean shouldReEnable(long nowMs, long disableDurationMs) {
        if (!waitingReEnable) {
            return false;
        }
        if (disableDurationMs <= 0L) {
            reset();
            return false;
        }
        if (nowMs - disabledAtMs < disableDurationMs) {
            return false;
        }
        reset();
        return true;
    }
}
