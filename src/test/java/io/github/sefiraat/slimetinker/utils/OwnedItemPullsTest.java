package io.github.sefiraat.slimetinker.utils;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

import static org.junit.jupiter.api.Assertions.*;

class OwnedItemPullsTest {

    @Test
    void preservesHalfwayAndDirectDestinations() {
        Location current = new Location(null, 2, 64, 8);
        Location source = new Location(null, 8, 70, 2);
        Location midpoint = OwnedItemPulls.destination(current, source, true);
        assertEquals(5.0, midpoint.getX());
        assertEquals(67.0, midpoint.getY());
        assertEquals(5.0, midpoint.getZ());
        Location direct = OwnedItemPulls.destination(current, source, false);
        assertEquals(source, direct);
        assertNotSame(source, direct);
    }

    @Test
    void malformedCoordinatesCannotEnterDirectTeleport() {
        assertTrue(OwnedItemPulls.finite(new Location(null, 1, 64, -5, 180, 15)));
        assertFalse(OwnedItemPulls.finite(new Location(null, Double.NaN, 64, 0)));
        assertFalse(OwnedItemPulls.finite(new Location(null, 0, Double.POSITIVE_INFINITY, 0)));
        assertFalse(OwnedItemPulls.finite(new Location(null, 0, 64, 0, Float.NaN, 0)));
    }

    @Test
    void delayedMagicTeleportRejectsDistantTarget() {
        Location initial = new Location(null, 2, 64, 8);
        assertTrue(OwnedItemPulls.stillNear(initial, new Location(null, 5, 68, 8)));
        assertFalse(OwnedItemPulls.stillNear(initial, new Location(null, 8, 64, 8)));
    }

    @Test
    void gravityRetainsHistoricalHalfBlockOffset() {
        Location current = new Location(null, 2, 64, 8);
        Location source = new Location(null, 8, 70, 2);
        Location midpoint = OwnedItemPulls.destination(current, source, true, 0.5);
        assertEquals(5.5, midpoint.getX());
        assertEquals(67.0, midpoint.getY());
        assertEquals(5.5, midpoint.getZ());
        assertEquals(2.0, current.getX());
        assertEquals(8.0, source.getX());
    }

    @Test
    void pendingTeleportIsNotDuplicatedAndFalseCompletionReleasesSlot() {
        var pending = new ConcurrentHashMap<UUID, Object>();
        UUID id = UUID.randomUUID();
        var first = new CompletableFuture<Boolean>();
        assertTrue(OwnedItemPulls.submit(pending, id, () -> first));
        assertFalse(OwnedItemPulls.submit(pending, id, () -> fail("duplicate teleport")));
        first.complete(false);
        assertTrue(pending.isEmpty());
        assertTrue(OwnedItemPulls.submit(pending, id, () -> CompletableFuture.completedFuture(true)));
        assertTrue(pending.isEmpty());
    }

    @Test
    void synchronousFailureReleasesSlot() {
        var pending = new ConcurrentHashMap<UUID, Object>();
        UUID id = UUID.randomUUID();
        assertThrows(IllegalStateException.class,
            () -> OwnedItemPulls.submit(pending, id, () -> { throw new IllegalStateException(); }));
        assertTrue(pending.isEmpty());
    }
}
