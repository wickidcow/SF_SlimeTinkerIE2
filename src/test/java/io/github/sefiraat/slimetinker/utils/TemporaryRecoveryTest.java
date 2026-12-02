package io.github.sefiraat.slimetinker.utils;

import org.junit.jupiter.api.Test;

import static io.github.sefiraat.slimetinker.utils.TemporaryRecovery.Decision.*;
import static org.junit.jupiter.api.Assertions.assertEquals;

class TemporaryRecoveryTest {
    private static final String ORIGINAL = "minecraft:lever[face=floor,facing=east,powered=false]";
    private static final String APPLIED = "minecraft:lever[face=floor,facing=east,powered=true]";
    private static final TemporaryRecovery.SavedBlock RECORD = new TemporaryRecovery.SavedBlock(
        ORIGINAL, APPLIED, "old-generation", "old-session", 15_000);

    @Test
    void activeSessionRetainsUntilItsExactDeadline() {
        assertEquals(RETAIN, TemporaryRecovery.decide(RECORD, APPLIED, "old-session", 14_999, false, null));
        assertEquals(RESTORE, TemporaryRecovery.decide(RECORD, APPLIED, "old-session", 15_000, false, null));
    }

    @Test
    void restartRestoresEvenWhenTheOldDeadlineHasNotArrived() {
        assertEquals(RESTORE, TemporaryRecovery.decide(RECORD, APPLIED, "new-session", 10_000, false, null));
    }

    @Test
    void unloadingOrLastReleaseCanRestoreAnActiveGeneration() {
        assertEquals(RESTORE, TemporaryRecovery.decide(RECORD, APPLIED, "old-session", 10_000, true, "old-generation"));
    }

    @Test
    void aDifferentBlockOrEditedPropertyIsPreservedAfterRestart() {
        assertEquals(DISCARD, TemporaryRecovery.decide(RECORD, "minecraft:stone", "new-session", 20_000, true, null));
        assertEquals(DISCARD, TemporaryRecovery.decide(RECORD,
            "minecraft:lever[face=floor,facing=west,powered=true]", "new-session", 20_000, true, null));
    }

    @Test
    void aStaleReleaseCannotRestoreOrDiscardANewerGeneration() {
        var replacement = new TemporaryRecovery.SavedBlock(ORIGINAL, APPLIED, "new-generation", "old-session", 30_000);
        assertEquals(RETAIN, TemporaryRecovery.decide(replacement, APPLIED, "old-session", 20_000, true, "old-generation"));
        assertEquals(RETAIN, TemporaryRecovery.decide(replacement, "minecraft:stone", "old-session", 20_000, true, "old-generation"));
    }

    @Test
    void replayAfterRestorationOnlyDiscardsTheCompletedJournal() {
        assertEquals(DISCARD, TemporaryRecovery.decide(RECORD, ORIGINAL, "new-session", 20_000, true, null));
    }

    @Test
    void journalingBeforeAnUnappliedMutationDoesNotReplaceTheOriginal() {
        assertEquals(DISCARD, TemporaryRecovery.decide(RECORD, ORIGINAL, "old-session", 10_000, false, null));
    }
}
