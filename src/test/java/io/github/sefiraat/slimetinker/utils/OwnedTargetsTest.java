package io.github.sefiraat.slimetinker.utils;

import org.junit.jupiter.api.Test;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class OwnedTargetsTest {

    @Test
    void ownedEffectRunsImmediately() {
        AtomicInteger calls = new AtomicInteger();
        OwnedTargets.dispatch(true, task -> fail("Local effect must not queue"),
            () -> fail("Local effect need not recheck range"), calls::incrementAndGet);
        assertEquals(1, calls.get());
    }

    @Test
    void foreignEffectWaitsForOwnerAndRechecksRange() {
        AtomicReference<Runnable> queued = new AtomicReference<>();
        AtomicInteger calls = new AtomicInteger();
        OwnedTargets.dispatch(false, queued::set, () -> true, calls::incrementAndGet);
        assertEquals(0, calls.get());
        queued.get().run();
        assertEquals(1, calls.get());
        OwnedTargets.dispatch(false, queued::set, () -> false, calls::incrementAndGet);
        queued.get().run();
        assertEquals(1, calls.get());
    }
}
