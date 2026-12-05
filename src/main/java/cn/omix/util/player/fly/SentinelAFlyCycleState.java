package cn.omix.util.player.fly;

/** Tracks SentinelA flight duration and auto-toggle restart wait timing. */
public final class SentinelAFlyCycleState {
    private long flyStartMs = -1L;
    private long disabledAtMs = -1L;
    private boolean waitingReEnable;

    public void reset() {
        flyStartMs = -1L;
        disabledAtMs = -1L;
        waitingReEnable = false;
    }

    public boolean isWaitingReEnable() {
        return waitingReEnable;
    }

    /**
     * Records active SentinelA flight at {@code nowMs}. Returns true once {@code maxFlyTimeMs}
     * has elapsed and enters the restart wait window.
     */
    public boolean shouldDisableForRestart(long nowMs, long maxFlyTimeMs) {
        if (maxFlyTimeMs <= 0L) {
            flyStartMs = -1L;
            return false;
        }
        if (flyStartMs < 0L) {
            flyStartMs = nowMs;
            return false;
        }
        if (nowMs - flyStartMs < maxFlyTimeMs) {
            return false;
        }
        flyStartMs = -1L;
        disabledAtMs = nowMs;
        waitingReEnable = true;
        return true;
    }

    /**
     * Returns true once {@code restartDelayMs} has elapsed since auto-disable and clears the wait.
     */
    public boolean shouldReEnable(long nowMs, long restartDelayMs) {
        if (!waitingReEnable) {
            return false;
        }
        if (nowMs - disabledAtMs < Math.max(0L, restartDelayMs)) {
            return false;
        }
        reset();
        return true;
    }
}
