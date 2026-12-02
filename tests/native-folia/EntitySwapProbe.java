package io.github.wickidcow.validation;

import io.github.sefiraat.slimetinker.utils.OwnedEntitySwaps;
import io.github.sefiraat.slimetinker.utils.OwnedItemPulls;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.ArmorStand;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicInteger;

/** Exercises the real async teleport events; no player or atomic-swap guarantee is implied. */
public final class EntitySwapProbe implements Listener {
    private enum Mode { ACCEPT, CANCEL_FIRST, CANCEL_SECOND, CANCEL_RETURN, MOVE_SECOND, MOVE_FIRST }

    private final JavaPlugin plugin;
    private final ConcurrentMap<UUID, Scenario> actors = new ConcurrentHashMap<>();

    private EntitySwapProbe(JavaPlugin plugin) {
        this.plugin = plugin;
    }

    /** Runs cancellation and independent-movement scenarios at a disposable owned location. */
    public static CompletableFuture<Void> exercise(JavaPlugin plugin, Location point) {
        EntitySwapProbe probe = new EntitySwapProbe(plugin);
        Bukkit.getPluginManager().registerEvents(probe, plugin);
        CompletableFuture<Void> done = CompletableFuture.completedFuture(null);
        for (Mode mode : Mode.values()) {
            done = done.thenCompose(ignored -> probe.scenario(point, mode));
        }
        return done.whenComplete((ignored, failure) -> HandlerList.unregisterAll(probe));
    }

    private CompletableFuture<Void> scenario(Location point, Mode mode) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        Bukkit.getRegionScheduler().execute(plugin, point, () -> {
            try {
                require(Bukkit.isOwnedByCurrentRegion(point), "swap setup outside owner");
                Location firstOrigin = point.clone();
                Location secondOrigin = point.clone().add(2, 0, 0);
                require(Bukkit.isOwnedByCurrentRegion(secondOrigin), "swap pair outside fixture owner");
                ArmorStand first = point.getWorld().spawn(firstOrigin, ArmorStand.class, stand -> {
                    stand.setGravity(false);
                    stand.setInvulnerable(true);
                    stand.setMarker(true);
                });
                ArmorStand second = point.getWorld().spawn(secondOrigin, ArmorStand.class, stand -> {
                    stand.setGravity(false);
                    stand.setInvulnerable(true);
                    stand.setMarker(true);
                });
                Scenario state = new Scenario(first, second, firstOrigin, secondOrigin, mode);
                actors.put(state.first, state);
                actors.put(state.second, state);
                CompletableFuture<OwnedEntitySwaps.Outcome> swap = OwnedEntitySwaps.swapOwned(first, second);
                require(!OwnedItemPulls.teleportOwned(first, firstOrigin, ignored -> {}), "first reservation missing");
                require(!OwnedItemPulls.teleportOwned(second, secondOrigin, ignored -> {}), "second reservation missing");
                swap.thenCombine(state.externalMove, (outcome, moved) -> {
                    require(moved, "independent movement was refused");
                    return outcome;
                }).whenComplete((outcome, failure) -> Bukkit.getRegionScheduler().execute(plugin, point, () -> {
                    try {
                        if (failure != null) throw new IllegalStateException("swap future failed", failure);
                        require(Bukkit.isOwnedByCurrentRegion(first) && Bukkit.isOwnedByCurrentRegion(second),
                            "swap observation outside entity owner");
                        OwnedEntitySwaps.Outcome expected = switch (mode) {
                            case ACCEPT -> OwnedEntitySwaps.Outcome.SWAPPED;
                            case CANCEL_FIRST -> OwnedEntitySwaps.Outcome.REFUSED;
                            case CANCEL_SECOND, MOVE_SECOND -> OwnedEntitySwaps.Outcome.RESTORED;
                            case CANCEL_RETURN, MOVE_FIRST -> OwnedEntitySwaps.Outcome.PARTIAL;
                        };
                        require(outcome == expected, "wrong swap outcome " + mode + ": " + outcome);
                        Location expectedFirst = mode == Mode.ACCEPT || mode == Mode.CANCEL_RETURN ? secondOrigin : firstOrigin;
                        Location expectedSecond = mode == Mode.ACCEPT ? firstOrigin : secondOrigin;
                        if (mode == Mode.MOVE_FIRST) expectedFirst = state.externalDestination;
                        if (mode == Mode.MOVE_SECOND) expectedSecond = state.externalDestination;
                        require(samePoint(first.getLocation(), expectedFirst), "wrong first destination for " + mode);
                        require(samePoint(second.getLocation(), expectedSecond), "wrong second destination for " + mode);
                        // Independent raw Folia teleportAsync calls omit Bukkit events.
                        // SlimeTinker's guarded moves must supply each cancellation hook.
                        int firstEvents = mode == Mode.CANCEL_SECOND || mode == Mode.CANCEL_RETURN || mode == Mode.MOVE_SECOND ? 2 : 1;
                        int secondEvents = mode == Mode.CANCEL_FIRST || mode == Mode.MOVE_SECOND ? 0 : 1;
                        require(state.firstEvents.get() == firstEvents,
                            "unexpected first teleport event count " + mode + ": " + state.firstEvents.get());
                        require(state.secondEvents.get() == secondEvents,
                            "unexpected second teleport event count " + mode + ": " + state.secondEvents.get());
                        actors.remove(state.first);
                        actors.remove(state.second);
                        // A later addon movement must be allowed after every terminal outcome.
                        CompletableFuture<Boolean> firstReleased = new CompletableFuture<>();
                        CompletableFuture<Boolean> secondReleased = new CompletableFuture<>();
                        require(OwnedItemPulls.teleportOwned(first, expectedFirst, firstReleased::complete),
                            "first reservation leaked after " + mode);
                        require(OwnedItemPulls.teleportOwned(second, expectedSecond, secondReleased::complete),
                            "second reservation leaked after " + mode);
                        CompletableFuture.allOf(firstReleased, secondReleased).whenComplete((ignored, releaseFailure) ->
                            Bukkit.getRegionScheduler().execute(plugin, point, () -> {
                                try {
                                    require(releaseFailure == null && firstReleased.join() && secondReleased.join(),
                                        "post-swap owner movement failed");
                                    require(Bukkit.isOwnedByCurrentRegion(first) && Bukkit.isOwnedByCurrentRegion(second),
                                        "cleanup outside owner");
                                    first.remove();
                                    second.remove();
                                    plugin.getLogger().info("TINKER_FOLIA_ENTITY_SWAP_PASS " + mode + " " + point);
                                    done.complete(null);
                                } catch (Throwable error) {
                                    done.completeExceptionally(error);
                                }
                            }));
                    } catch (Throwable error) {
                        done.completeExceptionally(error);
                    }
                }));
            } catch (Throwable failure) {
                done.completeExceptionally(failure);
            }
        });
        return done;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onTeleport(EntityTeleportEvent event) {
        UUID id = event.getEntity().getUniqueId();
        Scenario state = actors.get(id);
        if (state == null) return;
        if (state.first.equals(id)) {
            int attempt = state.firstEvents.incrementAndGet();
            if (state.mode == Mode.CANCEL_FIRST || (state.mode == Mode.CANCEL_RETURN && attempt > 1)) {
                event.setCancelled(true);
            }
            if (state.mode == Mode.MOVE_SECOND && attempt == 1) moveIndependently(state.secondActor, state);
        } else {
            state.secondEvents.incrementAndGet();
            if (state.mode == Mode.CANCEL_SECOND || state.mode == Mode.CANCEL_RETURN || state.mode == Mode.MOVE_FIRST) {
                event.setCancelled(true);
            }
            if (state.mode == Mode.MOVE_FIRST) moveIndependently(state.firstActor, state);
        }
    }

    private void moveIndependently(ArmorStand actor, Scenario state) {
        try {
            if (!actor.getScheduler().execute(plugin, () -> {
                try {
                    require(Bukkit.isOwnedByCurrentRegion(actor), "independent movement outside owner");
                    actor.teleportAsync(state.externalDestination.clone()).whenComplete((moved, failure) -> {
                        if (failure != null) state.externalMove.completeExceptionally(failure);
                        else state.externalMove.complete(Boolean.TRUE.equals(moved));
                    });
                } catch (Throwable failure) {
                    state.externalMove.completeExceptionally(failure);
                }
            }, () -> state.externalMove.complete(false), 1)) state.externalMove.complete(false);
        } catch (Throwable failure) {
            state.externalMove.completeExceptionally(failure);
        }
    }

    private static boolean samePoint(Location actual, Location expected) {
        return actual.getWorld().equals(expected.getWorld()) && actual.distanceSquared(expected) <= 1.0e-8;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private static final class Scenario {
        private final UUID first;
        private final UUID second;
        private final Mode mode;
        private final ArmorStand firstActor;
        private final ArmorStand secondActor;
        private final Location externalDestination;
        private final CompletableFuture<Boolean> externalMove;
        private final AtomicInteger firstEvents = new AtomicInteger();
        private final AtomicInteger secondEvents = new AtomicInteger();

        private Scenario(ArmorStand first, ArmorStand second, Location firstOrigin, Location secondOrigin, Mode mode) {
            this.first = first.getUniqueId();
            this.second = second.getUniqueId();
            this.firstActor = first;
            this.secondActor = second;
            this.mode = mode;
            this.externalDestination = (mode == Mode.MOVE_FIRST ? firstOrigin : secondOrigin).clone().add(4, 0, 0);
            this.externalMove = mode == Mode.MOVE_FIRST || mode == Mode.MOVE_SECOND
                ? new CompletableFuture<>() : CompletableFuture.completedFuture(true);
        }
    }
}
