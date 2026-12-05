package cn.omix.util.player.fly;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SentinelAFlyCycleStateTest {
    @Test
    void cyclesDisableAndReEnableAcrossConfiguredWindows() {
        SentinelAFlyCycleState state = new SentinelAFlyCycleState();

        assertFalse(state.shouldDisableForRestart(1_000L, 3_000L));
        assertFalse(state.isWaitingReEnable());
        assertFalse(state.shouldDisableForRestart(3_999L, 3_000L));

        assertTrue(state.shouldDisableForRestart(4_000L, 3_000L));
        assertTrue(state.isWaitingReEnable());

        assertFalse(state.shouldReEnable(4_199L, 200L));
        assertTrue(state.isWaitingReEnable());

        assertTrue(state.shouldReEnable(4_200L, 200L));
        assertFalse(state.isWaitingReEnable());
        assertFalse(state.shouldReEnable(4_300L, 200L));

        // Next flight cycle begins fresh from the first flight observation after re-enable.
        assertFalse(state.shouldDisableForRestart(4_250L, 3_000L));
        assertFalse(state.shouldDisableForRestart(7_249L, 3_000L));
        assertTrue(state.shouldDisableForRestart(7_250L, 3_000L));
    }

    @Test
    void zeroMaxFlyTimeDisablesAutoRestartAndClearsStartAnchor() {
        SentinelAFlyCycleState state = new SentinelAFlyCycleState();

        assertFalse(state.shouldDisableForRestart(1_000L, 3_000L));
        assertFalse(state.shouldDisableForRestart(2_000L, 0L));
        // Re-enabling a positive max fly time should count from now rather than the stale anchor.
        assertFalse(state.shouldDisableForRestart(4_500L, 3_000L));
        assertFalse(state.shouldDisableForRestart(7_499L, 3_000L));
        assertTrue(state.shouldDisableForRestart(7_500L, 3_000L));
    }

    @Test
    void zeroRestartDelayReEnablesOnFirstTickAndResetCancelsWait() {
        SentinelAFlyCycleState state = new SentinelAFlyCycleState();

        assertFalse(state.shouldDisableForRestart(100L, 500L));
        assertTrue(state.shouldDisableForRestart(600L, 500L));
        assertTrue(state.shouldReEnable(600L, 0L));
        assertFalse(state.isWaitingReEnable());

        assertFalse(state.shouldDisableForRestart(700L, 500L));
        assertTrue(state.shouldDisableForRestart(1_200L, 500L));
        state.reset();
        assertFalse(state.isWaitingReEnable());
        assertFalse(state.shouldReEnable(5_000L, 200L));
    }
}
