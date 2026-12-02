package io.github.sefiraat.slimetinker.utils;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class OwnedBlocksTest {
    @Test
    void foreignOwnershipNeverInvokesLiveProtectionProvider() {
        assertFalse(OwnedBlocks.guarded(() -> false, () -> fail("foreign protection access")));
        assertTrue(OwnedBlocks.guarded(() -> true, () -> true));
        assertFalse(OwnedBlocks.guarded(() -> true, () -> false));
    }

    @Test
    void protectionFailureDeniesRatherThanPermits() {
        assertFalse(OwnedBlocks.guarded(() -> true, () -> { throw new IllegalStateException(); }));
        assertFalse(OwnedBlocks.guarded(() -> true, () -> { throw new NoClassDefFoundError(); }));
    }

    @Test
    void allSevenBlocksRequirePermissionBeforeAnyMutation() {
        Location origin = new Location(null, 15, 64, -1);
        var area = OwnedBlocks.redstoneArea(origin);
        assertEquals(7, area.size());
        assertEquals(7, area.stream().distinct().count());
        assertTrue(area.contains(new Location(null, 16, 64, -1)));
        AtomicInteger checks = new AtomicInteger();
        assertFalse(OwnedBlocks.allAllowed(area, p -> checks.incrementAndGet() < 4));
        assertEquals(4, checks.get());
        assertTrue(OwnedBlocks.allAllowed(area, p -> true));
        assertEquals(new Location(null, 15, 64, -1), origin);
    }
}
