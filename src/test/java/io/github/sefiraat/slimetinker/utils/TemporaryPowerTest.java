package io.github.sefiraat.slimetinker.utils;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TemporaryPowerTest {
    @Test
    void overlappingPulsesRestoreOnlyAfterLastRelease() {
        var state = new TemporaryPower.State<>("power=7", "power=15");
        state.retain();
        assertFalse(state.release());
        assertTrue(state.matches("power=15"));
        assertTrue(state.release());
    }

    @Test
    void externallyChangedStateIsNotEligibleForRestoration() {
        var state = new TemporaryPower.State<>("unlit", "lit");
        assertFalse(state.matches("different-block"));
        assertFalse(state.matches("unlit"));
        assertTrue(state.release());
        assertTrue(state.matches("lit"));
    }

    @Test
    void lastReleaseCannotBeResurrectedByALateOverlapOrDuplicateRelease() {
        var state = new TemporaryPower.State<>("power=7", "power=15");
        assertTrue(state.release());
        assertFalse(state.retain());
        assertFalse(state.release());
    }
}
