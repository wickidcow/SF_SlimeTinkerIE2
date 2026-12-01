package io.github.sefiraat.slimetinker.runnables;

import java.util.Iterator;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Function;

/** Main-thread trail registry traversal; does not establish Folia ownership. */
final class TrailPlayerCleanup {

    private TrailPlayerCleanup() {
    }

    static <T> void visit(Set<UUID> players, Function<UUID, T> lookup, Consumer<T> action) {
        Iterator<UUID> iterator = players.iterator();
        while (iterator.hasNext()) {
            T player = lookup.apply(iterator.next());
            if (player == null) {
                iterator.remove();
            } else {
                action.accept(player);
            }
        }
    }
}
