package io.github.sefiraat.slimetinker.runnables;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.BiPredicate;

/** Limit pending work to one callback per UUID and cadence. */
final class PendingPlayerTicks {
    private final ConcurrentMap<UUID, Object> pending = new ConcurrentHashMap<>();

    boolean submit(UUID player, BiPredicate<Runnable, Runnable> scheduler, Runnable action) {
        Object token = new Object();
        if (pending.putIfAbsent(player, token) != null) return false;
        Runnable retire = () -> pending.remove(player, token);
        try {
            boolean accepted = scheduler.test(() -> {
                try {
                    if (pending.get(player) == token) action.run();
                } finally {
                    retire.run();
                }
            }, retire);
            if (!accepted) retire.run();
            return accepted;
        } catch (RuntimeException | Error e) {
            retire.run();
            throw e;
        }
    }

    void clear() {
        pending.clear();
    }
}
