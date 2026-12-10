package cn.omix.util.move;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RewoundFlagDisableStateTest {
    @Test
    void disablesOnFlagAndReEnablesAfterConfiguredDuration() {
        RewoundFlagDisableState state = new RewoundFlagDisableState();

        assertFalse(state.isWaitingReEnable());
        assertFalse(state.shouldReEnable(1_000L, 500L));

        assertTrue(state.onFlag(1_000L, 500L));
        assertTrue(state.isWaitingReEnable());
        assertFalse(state.shouldReEnable(1_499L, 500L));
        assertTrue(state.isWaitingReEnable());

        assertTrue(state.shouldReEnable(1_500L, 500L));
        assertFalse(state.isWaitingReEnable());
        assertFalse(state.shouldReEnable(2_000L, 500L));

        // Subsequent flags start a fresh disable window after re-enable.
        assertTrue(state.onFlag(2_100L, 300L));
        assertFalse(state.shouldReEnable(2_399L, 300L));
        assertTrue(state.shouldReEnable(2_400L, 300L));
        assertFalse(state.isWaitingReEnable());
    }

    @Test
    void zeroDurationDisablesFeatureAndCancelsPendingWait() {
        RewoundFlagDisableState state = new RewoundFlagDisableState();

        assertFalse(state.onFlag(1_000L, 0L));
        assertFalse(state.isWaitingReEnable());
        assertFalse(state.onFlag(1_000L, -50L));
        assertFalse(state.isWaitingReEnable());

        assertTrue(state.onFlag(2_000L, 500L));
        assertTrue(state.isWaitingReEnable());
        assertFalse(state.shouldReEnable(2_200L, 0L));
        assertFalse(state.isWaitingReEnable());
        assertFalse(state.shouldReEnable(3_000L, 500L));
    }

    @Test
    void resetCancelsPendingReEnable() {
        RewoundFlagDisableState state = new RewoundFlagDisableState();

        assertTrue(state.onFlag(1_000L, 500L));
        assertTrue(state.isWaitingReEnable());
        state.reset();
        assertFalse(state.isWaitingReEnable());
        assertFalse(state.shouldReEnable(5_000L, 500L));
    }
}
