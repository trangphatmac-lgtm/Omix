package cn.omix.util.world;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class ScaffoldKeepYStateTest {
    private final ScaffoldKeepYState state = new ScaffoldKeepYState();

    @Test
    void locksFirstPlacedYAcrossHeightChangesWithoutJumpOrSneak() {
        assertTrue(state.update(true, false, false, true, 64.0));
        assertEquals(63, state.getTargetY(64.0));
        assertTrue(state.allowsPlacementY(63));
        assertFalse(state.allowsPlacementY(62));

        state.onBlockPlaced(true, 63);

        // Even if the player lands on a higher block or drops lower without pressing jump/sneak,
        // KeepY must keep every block at Y = 63.
        assertTrue(state.update(true, false, false, true, 66.0));
        assertEquals(63, state.getTargetY(66.0));
        assertTrue(state.allowsPlacementY(63));
        assertFalse(state.allowsPlacementY(65));

        assertTrue(state.update(true, false, false, false, 62.5));
        assertEquals(63, state.getTargetY(62.5));
        assertFalse(state.allowsPlacementY(61));
    }

    @Test
    void disablesConstraintWhileJumpingAndLocksNewHeightAfterTowering() {
        state.update(true, false, false, true, 64.0);
        state.onBlockPlaced(true, 63);

        // Holding jump disables KeepY and allows placing higher blocks.
        assertFalse(state.update(true, true, false, true, 64.0));
        assertFalse(state.isActive());
        assertTrue(state.allowsPlacementY(64));
        state.onBlockPlaced(true, 64);

        assertFalse(state.update(true, true, false, false, 66.2));
        state.onBlockPlaced(true, 65);

        // Releasing jump re-enables KeepY locked at the newly built Y = 65.
        assertTrue(state.update(true, false, false, true, 66.0));
        assertEquals(65, state.getTargetY(66.0));
        assertTrue(state.allowsPlacementY(65));
        assertFalse(state.allowsPlacementY(63));
    }

    @Test
    void disablesConstraintWhileSneakingAndLocksNewHeightAfterDownwards() {
        state.update(true, false, false, true, 64.0);
        state.onBlockPlaced(true, 63);

        // Holding sneak disables KeepY so Downwards can place lower blocks.
        assertFalse(state.update(true, false, true, true, 64.0));
        assertFalse(state.isActive());
        assertTrue(state.allowsPlacementY(62));
        state.onBlockPlaced(true, 62);

        assertFalse(state.update(true, false, true, false, 63.0));
        state.onBlockPlaced(true, 61);

        // Releasing sneak resumes KeepY at the new lower level.
        assertTrue(state.update(true, false, false, true, 62.0));
        assertEquals(61, state.getTargetY(62.0));
        assertTrue(state.allowsPlacementY(61));
        assertFalse(state.allowsPlacementY(63));
    }

    @Test
    void shortMidAirJumpReleaseKeepsPreviousYUntilLandingOnNewPlatform() {
        state.update(true, false, false, true, 64.0);
        state.onBlockPlaced(true, 63);

        // Tap jump to hop onto a higher ledge without placing a block mid-air.
        assertFalse(state.update(true, true, false, true, 64.0));
        assertFalse(state.update(true, true, false, false, 64.8));

        // Release jump at apex while still airborne: do not mis-lock to 64 in mid-air.
        assertTrue(state.update(true, false, false, false, 65.1));
        assertEquals(63, state.getTargetY(65.1));

        // Land on a higher platform (Y = 65): sync locked Y to the new platform floor (64).
        assertTrue(state.update(true, false, false, true, 65.0));
        assertEquals(64, state.getTargetY(65.0));
    }

    @Test
    void airborneEnableFollowsFirstPlacementOrLandingInsteadOfStaleAirHeight() {
        // Enabled mid-air at Y = 70 without placing anything.
        assertTrue(state.update(true, false, false, false, 70.0));
        assertEquals(69, state.getTargetY(70.0));
        assertTrue(state.allowsPlacementY(69));

        // Still airborne at Y = 66, then lands at Y = 64 before placing.
        assertTrue(state.update(true, false, false, false, 66.0));
        assertEquals(65, state.getTargetY(66.0));

        assertTrue(state.update(true, false, false, true, 64.0));
        assertEquals(63, state.getTargetY(64.0));

        // AutoJump lift-off before first block keeps the grounded 63 reference.
        assertTrue(state.update(true, false, false, false, 65.2));
        assertEquals(63, state.getTargetY(65.2));
    }

    @Test
    void disablingKeepYResetsLockedCoordinate() {
        state.update(true, false, false, true, 64.0);
        state.onBlockPlaced(true, 63);

        assertFalse(state.update(false, false, false, true, 64.0));
        assertFalse(state.isActive());
        assertTrue(state.allowsPlacementY(100));

        // Re-enabling at a different height starts fresh.
        assertTrue(state.update(true, false, false, true, 80.0));
        assertEquals(79, state.getTargetY(80.0));
    }
}
