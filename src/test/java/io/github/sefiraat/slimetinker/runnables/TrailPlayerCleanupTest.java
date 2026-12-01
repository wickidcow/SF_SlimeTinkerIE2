package io.github.sefiraat.slimetinker.runnables;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;

class TrailPlayerCleanupTest {

    @Test
    void disconnectedPlayersDoNotInterruptRemainingTrails() {
        UUID offlineFirst = UUID.randomUUID();
        UUID onlineFirst = UUID.randomUUID();
        UUID offlineMiddle = UUID.randomUUID();
        UUID onlineLast = UUID.randomUUID();
        UUID offlineLast = UUID.randomUUID();
        Set<UUID> players = new LinkedHashSet<>(List.of(offlineFirst, onlineFirst,
            offlineMiddle, onlineLast, offlineLast));
        Map<UUID, String> online = Map.of(onlineFirst, "first", onlineLast, "last");
        List<String> visited = new ArrayList<>();

        TrailPlayerCleanup.visit(players, online::get, visited::add);

        assertEquals(List.of("first", "last"), visited);
        assertEquals(Set.of(onlineFirst, onlineLast), players);
        visited.clear();
        TrailPlayerCleanup.visit(players, online::get, visited::add);
        assertEquals(List.of("first", "last"), visited);
    }

    @Test
    void allOfflineAndEmptyRegistriesAreSafe() {
        Set<UUID> players = new LinkedHashSet<>(List.of(UUID.randomUUID(), UUID.randomUUID()));
        List<String> visited = new ArrayList<>();
        Map<UUID, String> online = Map.of();

        TrailPlayerCleanup.visit(players, online::get, visited::add);
        TrailPlayerCleanup.visit(players, online::get, visited::add);

        assertEquals(Set.of(), players);
        assertEquals(List.of(), visited);
    }
}
