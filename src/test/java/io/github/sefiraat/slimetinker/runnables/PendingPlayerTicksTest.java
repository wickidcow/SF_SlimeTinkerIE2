package io.github.sefiraat.slimetinker.runnables;

import org.junit.jupiter.api.Test;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BiPredicate;
import static org.junit.jupiter.api.Assertions.*;

class PendingPlayerTicksTest {
    private final PendingPlayerTicks ticks = new PendingPlayerTicks();
    private final UUID id = UUID.randomUUID();
    private final AtomicReference<Runnable> run = new AtomicReference<>();
    private final AtomicReference<Runnable> retire = new AtomicReference<>();
    private final AtomicInteger calls = new AtomicInteger();
    private final BiPredicate<Runnable, Runnable> queue = (r,c) -> {
        run.set(r); retire.set(c); return true;
    };

    @Test void noBacklogWhilePending() {
        assertTrue(ticks.submit(id, queue, calls::incrementAndGet));
        assertFalse(ticks.submit(id, queue, calls::incrementAndGet));
        run.get().run();
        assertEquals(1, calls.get());
        assertTrue(ticks.submit(id, queue, calls::incrementAndGet));
    }

    @Test void retirementCannotClearNewRegistration() {
        assertTrue(ticks.submit(id, queue, calls::incrementAndGet));
        Runnable stale = run.get(), retired = retire.get();
        retired.run();
        assertTrue(ticks.submit(id, queue, calls::incrementAndGet));
        stale.run(); retired.run();
        assertEquals(0, calls.get());
        assertFalse(ticks.submit(id, queue, calls::incrementAndGet));
        run.get().run();
        assertEquals(1, calls.get());
    }

    @Test void rejectionAndExceptionReleaseSlot() {
        assertFalse(ticks.submit(id, (r,c) -> false, calls::incrementAndGet));
        assertThrows(IllegalStateException.class, () -> ticks.submit(id,
            (r,c) -> { throw new IllegalStateException(); }, calls::incrementAndGet));
        assertTrue(ticks.submit(id, queue, () -> { throw new IllegalStateException(); }));
        assertThrows(IllegalStateException.class, () -> run.get().run());
        assertTrue(ticks.submit(id, queue, calls::incrementAndGet));
    }

    @Test void stopInvalidatesQueuedWork() {
        assertTrue(ticks.submit(id, queue, calls::incrementAndGet));
        ticks.clear();
        run.get().run();
        assertEquals(0, calls.get());
    }
}
