package io.github.sefiraat.slimetinker.runnables.event;

import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RemovePoweredStateTest {

    private final BoundingBox search = new BoundingBox(-1, -1, -1, 1, 1, 1);

    @Test
    void playerBoundingBoxOverlapKeepsPower() {
        assertTrue(RemovePoweredState.inRange(true,
            new BoundingBox(0.8, 0, -0.3, 1.4, 1.8, 0.3), search));
    }

    @Test
    void distantOrDifferentWorldPlayerDoesNotKeepPower() {
        assertFalse(RemovePoweredState.inRange(true,
            new BoundingBox(1.1, 0, -0.3, 1.7, 1.8, 0.3), search));
        assertFalse(RemovePoweredState.inRange(false,
            new BoundingBox(-0.3, 0, -0.3, 0.3, 1.8, 0.3), search));
    }
}
