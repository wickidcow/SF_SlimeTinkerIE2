package io.github.sefiraat.slimetinker.listeners;

import org.junit.jupiter.api.Test;
import java.util.ArrayList;
import java.util.List;
import static org.junit.jupiter.api.Assertions.*;

class ProtectedDeathRetentionTest {
    private record Stack(String id, int count, String metadata) {}

    @Test
    void transfersExactProtectedStacksWithoutCloningOrDuplicating() {
        Stack first = new Stack("tool", 1, "historical-pdc");
        Stack second = new Stack("tool", 1, "historical-pdc");
        Stack ordinary = new Stack("stone", 64, "");
        Stack otherPlugin = new Stack("existing", 5, "other");
        var drops = new ArrayList<>(List.of(first, ordinary, second));
        var kept = new ArrayList<>(List.of(otherPlugin));

        EntityKilledListener.retainProtected(drops, kept, item -> item.id().equals("tool"));

        assertEquals(List.of(ordinary), drops);
        assertEquals(List.of(otherPlugin, first, second), kept);
        assertSame(first, kept.get(1));
        assertSame(second, kept.get(2));
        EntityKilledListener.retainProtected(drops, kept, item -> item.id().equals("tool"));
        assertEquals(3, kept.size());
    }

    @Test
    void ordinaryDropsRemainUnchanged() {
        var drops = new ArrayList<>(List.of("a", "b"));
        var kept = new ArrayList<String>();
        EntityKilledListener.retainProtected(drops, kept, item -> false);
        assertEquals(List.of("a", "b"), drops);
        assertTrue(kept.isEmpty());
    }
}
