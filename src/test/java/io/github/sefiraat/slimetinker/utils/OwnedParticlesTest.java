package io.github.sefiraat.slimetinker.utils;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class OwnedParticlesTest {

    @Test
    void ownedLocationRunsImmediatelyWithoutScheduling() {
        Location original = new Location(null, 15.5, 64, 0);
        AtomicInteger runs = new AtomicInteger();
        OwnedParticles.dispatch(original, point -> true,
            (point, task) -> fail("Owned visual must not enqueue"),
            point -> {
                assertEquals(original, point);
                assertNotSame(original, point);
                runs.incrementAndGet();
            });
        assertEquals(1, runs.get());
    }

    @Test
    void foreignLocationQueuesExactlyOnceAndRetainsDestinationSnapshot() {
        Location original = new Location(null, 16.5, 64, 0);
        AtomicReference<Runnable> queued = new AtomicReference<>();
        AtomicReference<Location> destination = new AtomicReference<>();
        AtomicInteger runs = new AtomicInteger();
        OwnedParticles.dispatch(original, point -> false,
            (point, task) -> {
                assertNull(queued.get());
                destination.set(point);
                queued.set(task);
            }, point -> {
                assertEquals(16.5, point.getX());
                assertEquals(destination.get(), point);
                runs.incrementAndGet();
            });
        assertEquals(0, runs.get());
        original.add(100, 0, 0);
        assertNotNull(queued.get());
        queued.get().run();
        assertEquals(1, runs.get());
    }
}
