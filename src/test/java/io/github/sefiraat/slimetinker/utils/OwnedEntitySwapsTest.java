package io.github.sefiraat.slimetinker.utils;

import org.bukkit.Location;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class OwnedEntitySwapsTest {
    @Test
    void secondLegWaitsForFirstAndSuccessfulSwapNeverCompensates() {
        List<String> calls = new ArrayList<>();
        var first = new CompletableFuture<Boolean>();
        var second = new CompletableFuture<Boolean>();
        var work = OwnedEntitySwaps.coordinate(() -> {
            calls.add("first");
            return first;
        }, () -> {
            calls.add("second");
            return second;
        }, () -> fail("successful swap must not compensate"), failure -> fail(failure));
        assertEquals(List.of("first"), calls);
        assertFalse(work.isDone());
        first.complete(true);
        assertEquals(List.of("first", "second"), calls);
        assertFalse(work.isDone());
        second.complete(true);
        assertEquals(OwnedEntitySwaps.Outcome.SWAPPED, work.join());
    }

    @Test
    void firstCancellationDoesNotMoveSecondOrRequestCompensation() {
        var work = OwnedEntitySwaps.coordinate(() -> CompletableFuture.completedFuture(false),
            () -> fail("second leg after cancellation"), () -> fail("compensation after cancellation"),
            failure -> fail(failure));
        assertEquals(OwnedEntitySwaps.Outcome.REFUSED, work.join());
    }

    @Test
    void secondCancellationWaitsForActualCompensationCompletion() {
        var returnMove = new CompletableFuture<Boolean>();
        var work = OwnedEntitySwaps.coordinate(() -> CompletableFuture.completedFuture(true),
            () -> CompletableFuture.completedFuture(false), () -> returnMove, failure -> fail(failure));
        assertFalse(work.isDone());
        returnMove.complete(true);
        assertEquals(OwnedEntitySwaps.Outcome.RESTORED, work.join());
    }

    @Test
    void compensationCancellationIsReportedAsPartialWithoutRetrying() {
        AtomicInteger attempts = new AtomicInteger();
        var work = OwnedEntitySwaps.coordinate(() -> CompletableFuture.completedFuture(true),
            () -> CompletableFuture.completedFuture(false), () -> {
                attempts.incrementAndGet();
                return CompletableFuture.completedFuture(false);
            }, failure -> fail(failure));
        assertEquals(OwnedEntitySwaps.Outcome.PARTIAL, work.join());
        assertEquals(1, attempts.get());
    }

    @Test
    void thrownSecondLegAndExceptionalCompensationCompleteWithoutLeakingWork() {
        List<Throwable> failures = new ArrayList<>();
        var work = OwnedEntitySwaps.coordinate(() -> CompletableFuture.completedFuture(true),
            () -> { throw new IllegalStateException("retired second"); },
            () -> CompletableFuture.failedFuture(new IllegalStateException("refused return")), failures::add);
        assertEquals(OwnedEntitySwaps.Outcome.PARTIAL, work.join());
        assertEquals(2, failures.size());
    }

    @Test
    void failedFirstLegReportsFailureAndDoesNotMoveSecond() {
        List<Throwable> failures = new ArrayList<>();
        var work = OwnedEntitySwaps.coordinate(() -> CompletableFuture.failedFuture(new IllegalStateException("first")),
            () -> fail("second after failed first"), () -> fail("return after failed first"), failures::add);
        assertEquals(OwnedEntitySwaps.Outcome.REFUSED, work.join());
        assertEquals(1, failures.size());
    }

    @Test
    void sharedPairReservationBlocksAttractionAndReleasesOnRefusal() {
        var pending = new ConcurrentHashMap<UUID, Object>();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        var pair = OwnedItemPulls.reserve(pending, first, second);
        assertNotNull(pair);
        assertNull(OwnedItemPulls.reserve(pending, second, first));
        assertFalse(OwnedItemPulls.submit(pending, first, () -> fail("concurrent attraction")));
        assertFalse(OwnedItemPulls.submit(pending, second, () -> fail("concurrent recall")));
        pair.close();
        assertTrue(pending.isEmpty());
        assertTrue(OwnedItemPulls.submit(pending, second, () -> CompletableFuture.completedFuture(false)));
        assertTrue(pending.isEmpty());
    }

    @Test
    void busySecondReleasesFirstAndStaleReleaseCannotClearNewReservation() {
        var pending = new ConcurrentHashMap<UUID, Object>();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        Object occupied = new Object();
        pending.put(second, occupied);
        assertNull(OwnedItemPulls.reserve(pending, first, second));
        assertFalse(pending.containsKey(first));
        assertSame(occupied, pending.get(second));
        pending.clear();
        var old = OwnedItemPulls.reserve(pending, first, second);
        old.close();
        var newer = OwnedItemPulls.reserve(pending, first, second);
        old.close();
        assertEquals(2, pending.size());
        newer.close();
        assertTrue(pending.isEmpty());
    }

    @Test
    void cancellingObserverDoesNotReleaseReservedEntitiesBeforeWorkFinishes() {
        var pending = new ConcurrentHashMap<UUID, Object>();
        UUID first = UUID.randomUUID();
        UUID second = UUID.randomUUID();
        var pair = OwnedItemPulls.reserve(pending, first, second);
        var firstMove = new CompletableFuture<Boolean>();
        var work = OwnedEntitySwaps.coordinate(() -> firstMove,
            () -> CompletableFuture.completedFuture(true), () -> fail("unexpected return"), failure -> fail(failure));
        work.whenComplete((outcome, failure) -> pair.close());
        var observer = work.copy();
        assertTrue(observer.cancel(false));
        assertEquals(2, pending.size());
        firstMove.complete(true);
        assertEquals(OwnedEntitySwaps.Outcome.SWAPPED, work.join());
        assertTrue(pending.isEmpty());
    }

    @Test
    void compensationRejectsIndependentMovementAndMalformedLocations() {
        Location expected = new Location(null, 4.5, 80, 8.5);
        assertTrue(OwnedEntitySwaps.atSnapshot(expected, expected.clone()));
        assertTrue(OwnedEntitySwaps.atSnapshot(expected, new Location(null, 4.5, 80, 8.5, 90, 30)));
        assertTrue(OwnedEntitySwaps.atSnapshot(expected, expected.clone().add(0.6, 0, 0.7)));
        assertTrue(OwnedEntitySwaps.atSnapshot(expected, expected.clone().add(1.0, 0, 0)));
        assertFalse(OwnedEntitySwaps.atSnapshot(expected, expected.clone().add(1.01, 0, 0)));
        assertFalse(OwnedEntitySwaps.atSnapshot(expected, new Location(null, Double.NaN, 80, 8.5)));
    }
}
