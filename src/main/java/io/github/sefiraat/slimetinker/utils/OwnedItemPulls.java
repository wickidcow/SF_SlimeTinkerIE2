package io.github.sefiraat.slimetinker.utils;

import io.github.sefiraat.slimetinker.SlimeTinker;
import org.bukkit.Bukkit;
import org.bukkit.Effect;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

import java.util.UUID;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import java.util.function.Consumer;

/** Attraction traits share one nonblocking teleport token per entity. */
public final class OwnedItemPulls {

    private static final ConcurrentMap<UUID, Object> IN_FLIGHT = new ConcurrentHashMap<>();
    private static final Set<PendingMove> WAITING = ConcurrentHashMap.newKeySet();

    private OwnedItemPulls() {}

    public static void pull(Player source, Item item, double range, Location origin, boolean halfway) {
        Location snapshot = origin.clone();
        OwnedTargets.nearby(source, item, range, target -> pullOwned(target, snapshot, halfway));
    }

    public static void pullOwned(Entity target, Location origin, boolean halfway) {
        pullOwned(target, origin, halfway, 0.0);
    }

    public static void pullOwned(Entity target, Location origin, boolean halfway, double horizontalOffset) {
        if (!org.bukkit.Bukkit.isOwnedByCurrentRegion(target)) {
            throw new IllegalStateException("Attraction outside target owner");
        }
        if (!target.isValid() || !target.getWorld().equals(origin.getWorld())) return;
        Location destination = destination(target.getLocation(), origin, halfway, horizontalOffset);
        submit(IN_FLIGHT, target.getUniqueId(), () -> OwnedTeleports.move(target, destination));
    }

    /**
     * Direct movement, including deliberate cross-world recall, shares the same
     * per-entity token as attraction. Completion only touches the player's owner.
     */
    public static boolean teleportOwned(Player player, Location destination, Consumer<Boolean> completion) {
        return teleportOwned((Entity) player, destination, completion);
    }

    /** Requests movement on the next entity tick so the triggering event can finish safely. */
    public static boolean teleportOwned(Entity target, Location destination, Consumer<Boolean> completion) {
        if (!Bukkit.isOwnedByCurrentRegion(target)) {
            throw new IllegalStateException("Entity teleport outside owner");
        }
        if (!available(target) || destination == null
            || destination.getWorld() == null || !finite(destination)) return false;
        SlimeTinker plugin = SlimeTinker.getInstance();
        if (plugin == null || !plugin.isEnabled()) return false;
        Location point = destination.clone();
        return submit(IN_FLIGHT, target.getUniqueId(), () -> {
            CompletableFuture<Boolean> future = runOwnedLater(target, () -> OwnedTeleports.move(target, point));
            future.whenComplete((success, failure) -> {
                if (!plugin.isEnabled()) return;
                target.getScheduler().execute(plugin, () -> {
                    if (plugin.isEnabled() && Bukkit.isOwnedByCurrentRegion(target) && available(target)) {
                        completion.accept(failure == null && Boolean.TRUE.equals(success));
                    }
                }, null, 1);
            });
            return future;
        });
    }

    static boolean available(Entity target) {
        return target.isValid() && (!(target instanceof Player player) || player.isOnline());
    }

    /** Changes facing at the entity's current position when its next owner tick runs. */
    public static boolean faceOwned(Entity target, Vector direction) {
        if (!Bukkit.isOwnedByCurrentRegion(target)) {
            throw new IllegalStateException("Entity facing outside owner");
        }
        if (!available(target) || direction == null || !Double.isFinite(direction.getX())
            || !Double.isFinite(direction.getY()) || !Double.isFinite(direction.getZ())
            || direction.lengthSquared() == 0) return false;
        Vector facing = direction.clone();
        return submit(IN_FLIGHT, target.getUniqueId(), () -> runOwnedLater(target,
            () -> OwnedTeleports.move(target, target.getLocation().setDirection(facing))));
    }

    /** Every delayed action is claimed once, including retirement and disable paths. */
    static CompletableFuture<Boolean> runOwnedLater(Entity target, Supplier<CompletableFuture<Boolean>> action) {
        SlimeTinker plugin = SlimeTinker.getInstance();
        if (plugin == null || !plugin.isEnabled()) return CompletableFuture.completedFuture(false);
        PendingMove waiting = new PendingMove();
        WAITING.add(waiting);
        waiting.result.whenComplete((success, failure) -> WAITING.remove(waiting));
        try {
            if (!plugin.isEnabled() || !target.getScheduler().execute(plugin, () -> {
                if (!waiting.claimed.compareAndSet(false, true)) return;
                WAITING.remove(waiting);
                try {
                    if (!plugin.isEnabled() || !Bukkit.isOwnedByCurrentRegion(target) || !available(target)) {
                        waiting.result.complete(false);
                        return;
                    }
                    action.get().whenComplete((success, failure) -> {
                        if (failure != null) waiting.result.completeExceptionally(failure);
                        else waiting.result.complete(Boolean.TRUE.equals(success));
                    });
                } catch (RuntimeException | Error failure) {
                    waiting.result.completeExceptionally(failure);
                }
            }, waiting::cancel, 1)) waiting.cancel();
        } catch (RuntimeException | Error failure) {
            if (waiting.claimed.compareAndSet(false, true)) waiting.result.completeExceptionally(failure);
        }
        return waiting.result;
    }

    /** Stops callbacks that have not started; in-flight API futures retain their completion handlers. */
    public static void shutdown() {
        for (PendingMove waiting : WAITING) waiting.cancel();
    }

    private static final class PendingMove {
        private final AtomicBoolean claimed = new AtomicBoolean();
        private final CompletableFuture<Boolean> result = new CompletableFuture<>();

        private void cancel() {
            if (claimed.compareAndSet(false, true)) result.complete(false);
        }
    }

    static Reservation reserve(UUID first, UUID second) {
        return reserve(IN_FLIGHT, first, second);
    }

    static Reservation reserve(ConcurrentMap<UUID, Object> pending, UUID first, UUID second) {
        if (first.equals(second)) return null;
        Object token = new Object();
        if (pending.putIfAbsent(first, token) != null) return null;
        if (pending.putIfAbsent(second, token) != null) {
            pending.remove(first, token);
            return null;
        }
        return new Reservation(pending, first, second, token);
    }

    static final class Reservation implements AutoCloseable {
        private final ConcurrentMap<UUID, Object> pending;
        private final UUID first;
        private final UUID second;
        private final Object token;

        private Reservation(ConcurrentMap<UUID, Object> pending, UUID first, UUID second, Object token) {
            this.pending = pending;
            this.first = first;
            this.second = second;
            this.token = token;
        }

        @Override
        public void close() {
            pending.remove(first, token);
            pending.remove(second, token);
        }
    }

    static boolean finite(Location point) {
        return Double.isFinite(point.getX()) && Double.isFinite(point.getY()) && Double.isFinite(point.getZ())
            && Float.isFinite(point.getYaw()) && Float.isFinite(point.getPitch());
    }

    /**
     * Check the destination on its region, then request movement on the entity owner.
     * Do not wait for another region or load an unloaded destination merely for a trait.
     */
    public static void teleportToAirOwned(Entity target, Location destination, Location effectOrigin) {
        if (!Bukkit.isOwnedByCurrentRegion(target)) {
            throw new IllegalStateException("Magic teleport outside target owner");
        }
        if (!target.isValid() || destination == null || destination.getWorld() == null
            || !finite(destination) || effectOrigin == null || !finite(effectOrigin)) return;
        Location initial = target.getLocation();
        Location point = destination.clone();
        Location visual = effectOrigin.clone();
        SlimeTinker plugin = SlimeTinker.getInstance();
        if (plugin == null || !plugin.isEnabled()) return;
        submit(IN_FLIGHT, target.getUniqueId(), () -> {
            PendingMove destinationCheck = new PendingMove();
            CompletableFuture<Boolean> result = destinationCheck.result;
            WAITING.add(destinationCheck);
            result.whenComplete((success, failure) -> WAITING.remove(destinationCheck));
            Runnable check = () -> {
                if (!destinationCheck.claimed.compareAndSet(false, true)) return;
                WAITING.remove(destinationCheck);
                try {
                    if (!plugin.isEnabled()) { result.complete(false); return; }
                    if (!Bukkit.isOwnedByCurrentRegion(point)) {
                        throw new IllegalStateException("Magic destination outside region owner");
                    }
                    World world = point.getWorld();
                    if (world == null || point.getBlockY() < world.getMinHeight()
                        || point.getBlockY() >= world.getMaxHeight()
                        || !world.isChunkLoaded(point.getBlockX() >> 4, point.getBlockZ() >> 4)
                        || point.getBlock().getType() != Material.AIR) {
                        result.complete(false);
                        return;
                    }
                    runOwnedLater(target, () -> stillNear(initial, target.getLocation())
                        ? OwnedTeleports.move(target, point, true) : CompletableFuture.completedFuture(false))
                        .whenComplete((success, failure) -> {
                            if (failure != null) result.completeExceptionally(failure);
                            else result.complete(Boolean.TRUE.equals(success));
                            if (Boolean.TRUE.equals(success) && plugin.isEnabled()) {
                                OwnedParticles.play(Effect.ENDEREYE_LAUNCH, visual, 10);
                            }
                        });
                } catch (RuntimeException | Error failure) {
                    result.completeExceptionally(failure);
                }
            };
            try {
                if (Bukkit.isOwnedByCurrentRegion(point)) check.run();
                else Bukkit.getRegionScheduler().execute(plugin, point, check);
            } catch (RuntimeException | Error failure) {
                destinationCheck.claimed.set(true);
                result.completeExceptionally(failure);
            }
            return result;
        });
    }

    static boolean stillNear(Location initial, Location current) {
        if (!java.util.Objects.equals(initial.getWorld(), current.getWorld())) return false;
        double dx = initial.getX() - current.getX();
        double dy = initial.getY() - current.getY();
        double dz = initial.getZ() - current.getZ();
        return dx * dx + dy * dy + dz * dz <= 25.0;
    }

    static Location destination(Location current, Location origin, boolean halfway) {
        return destination(current, origin, halfway, 0.0);
    }

    static Location destination(Location current, Location origin, boolean halfway, double horizontalOffset) {
        Location destination = halfway
            ? WorldUtils.getMid(current.getWorld(), current.getX(), current.getY(), current.getZ(),
                origin.getX(), origin.getY(), origin.getZ())
            : origin.clone();
        return destination.add(horizontalOffset, 0, horizontalOffset);
    }

    static boolean submit(ConcurrentMap<UUID, Object> pending, UUID id,
                          Supplier<CompletableFuture<Boolean>> teleport) {
        Object token = new Object();
        if (pending.putIfAbsent(id, token) != null) return false;
        try {
            teleport.get().whenComplete((success, failure) -> {
                pending.remove(id, token);
                if (failure != null) {
                    SlimeTinker plugin = SlimeTinker.getInstance();
                    if (plugin != null) plugin.getLogger().log(java.util.logging.Level.WARNING,
                        "Attraction teleport failed for " + id, failure);
                }
            });
            return true;
        } catch (RuntimeException | Error failure) {
            pending.remove(id, token);
            throw failure;
        }
    }
}
