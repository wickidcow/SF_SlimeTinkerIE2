package io.github.sefiraat.slimetinker.utils;

import io.github.sefiraat.slimetinker.SlimeTinker;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;

import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import java.util.function.Supplier;
import java.util.logging.Level;

/** Sequential, cancellable entity movement with guarded compensation; never an atomic teleport. */
public final class OwnedEntitySwaps {
    public enum Outcome {
        SWAPPED,
        REFUSED,
        RESTORED,
        PARTIAL
    }

    private OwnedEntitySwaps() {}

    /**
     * Starts from two live entities owned by this thread. Both UUIDs remain
     * reserved through completion or compensation. Cancelling the returned
     * observation future cannot cancel an API teleport or release its reservation.
     */
    public static CompletableFuture<Outcome> swapOwned(Entity first, Entity second) {
        if (first == null || second == null || first == second
            || !Bukkit.isOwnedByCurrentRegion(first) || !Bukkit.isOwnedByCurrentRegion(second)) {
            return CompletableFuture.completedFuture(Outcome.REFUSED);
        }
        SlimeTinker plugin = SlimeTinker.getInstance();
        if (plugin == null || !plugin.isEnabled() || !OwnedItemPulls.available(first) || !OwnedItemPulls.available(second)) {
            return CompletableFuture.completedFuture(Outcome.REFUSED);
        }
        Location firstOrigin = first.getLocation();
        Location secondOrigin = second.getLocation();
        if (!Objects.equals(firstOrigin.getWorld(), secondOrigin.getWorld())
            || !OwnedItemPulls.finite(firstOrigin) || !OwnedItemPulls.finite(secondOrigin)) {
            return CompletableFuture.completedFuture(Outcome.REFUSED);
        }
        OwnedItemPulls.Reservation reservation = OwnedItemPulls.reserve(first.getUniqueId(), second.getUniqueId());
        if (reservation == null) return CompletableFuture.completedFuture(Outcome.REFUSED);

        Consumer<Throwable> report = failure -> plugin.getLogger().log(Level.WARNING,
            "Mixed Metal movement failed; retaining cancellation and attempting only guarded compensation", failure);
        try {
            CompletableFuture<Outcome> work = coordinate(
                () -> move(first, firstOrigin, secondOrigin),
                () -> OwnedItemPulls.runOwnedLater(first, () -> atSnapshot(secondOrigin, first.getLocation())
                    ? move(second, secondOrigin, firstOrigin) : CompletableFuture.completedFuture(false)),
                () -> move(first, secondOrigin, firstOrigin), report);
            CompletableFuture<Outcome> released = work.whenComplete((outcome, failure) -> {
                reservation.close();
                if (outcome == Outcome.PARTIAL) {
                    plugin.getLogger().warning("Mixed Metal swap stopped after a partial move: the second move and "
                        + "guarded return were refused, or an entity moved away. No forced return was attempted.");
                }
            });
            return released.copy();
        } catch (RuntimeException | Error failure) {
            reservation.close();
            throw failure;
        }
    }

    private static CompletableFuture<Boolean> move(Entity entity, Location expected, Location destination) {
        return OwnedItemPulls.runOwnedLater(entity, () -> atSnapshot(expected, entity.getLocation())
            ? OwnedTeleports.move(entity, destination, true) : CompletableFuture.completedFuture(false));
    }

    /**
     * Allow up to one block of normal tick motion, including damage knockback.
     * A larger displacement or world change refuses the next leg or return.
     */
    static boolean atSnapshot(Location expected, Location current) {
        if (!Objects.equals(expected.getWorld(), current.getWorld())
            || !OwnedItemPulls.finite(expected) || !OwnedItemPulls.finite(current)) return false;
        double dx = expected.getX() - current.getX();
        double dy = expected.getY() - current.getY();
        double dz = expected.getZ() - current.getZ();
        return dx * dx + dy * dy + dz * dz <= 1.0;
    }

    static CompletableFuture<Outcome> coordinate(Supplier<CompletableFuture<Boolean>> first,
                                                 Supplier<CompletableFuture<Boolean>> second,
                                                 Supplier<CompletableFuture<Boolean>> compensate,
                                                 Consumer<Throwable> report) {
        return attempt(first, report).thenCompose(firstMoved -> {
            if (!firstMoved) return CompletableFuture.completedFuture(Outcome.REFUSED);
            return attempt(second, report).thenCompose(secondMoved -> {
                if (secondMoved) return CompletableFuture.completedFuture(Outcome.SWAPPED);
                return attempt(compensate, report).thenApply(restored -> restored ? Outcome.RESTORED : Outcome.PARTIAL);
            });
        });
    }

    private static CompletableFuture<Boolean> attempt(Supplier<CompletableFuture<Boolean>> action,
                                                       Consumer<Throwable> report) {
        try {
            return action.get().handle((success, failure) -> {
                if (failure != null) report.accept(failure);
                return failure == null && Boolean.TRUE.equals(success);
            });
        } catch (RuntimeException | Error failure) {
            report.accept(failure);
            return CompletableFuture.completedFuture(false);
        }
    }
}
