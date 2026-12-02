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

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;

/** Attraction traits share one nonblocking teleport token per entity. */
public final class OwnedItemPulls {

    private static final ConcurrentMap<UUID, Object> IN_FLIGHT = new ConcurrentHashMap<>();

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
        submit(IN_FLIGHT, target.getUniqueId(), () -> target.teleportAsync(destination));
    }

    /**
     * Check the destination on its region, then request movement on the entity owner.
     * Do not wait for another region or load an unloaded destination merely for a trait.
     */
    public static void teleportToAirOwned(Entity target, Location destination, Location effectOrigin) {
        if (!Bukkit.isOwnedByCurrentRegion(target)) {
            throw new IllegalStateException("Magic teleport outside target owner");
        }
        if (!target.isValid()) return;
        Location initial = target.getLocation();
        Location point = destination.clone();
        Location visual = effectOrigin.clone();
        SlimeTinker plugin = SlimeTinker.getInstance();
        submit(IN_FLIGHT, target.getUniqueId(), () -> {
            CompletableFuture<Boolean> result = new CompletableFuture<>();
            Runnable check = () -> {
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
                    Runnable move = () -> {
                        try {
                            if (!plugin.isEnabled()) { result.complete(false); return; }
                            if (!Bukkit.isOwnedByCurrentRegion(target)) {
                                throw new IllegalStateException("Magic movement outside target owner");
                            }
                            if (!target.isValid() || !stillNear(initial, target.getLocation())) {
                                result.complete(false);
                                return;
                            }
                            target.teleportAsync(point).whenComplete((success, failure) -> {
                                if (failure != null) {
                                    result.completeExceptionally(failure);
                                    return;
                                }
                                result.complete(success);
                                if (Boolean.TRUE.equals(success) && plugin.isEnabled()) {
                                    OwnedParticles.play(Effect.ENDEREYE_LAUNCH, visual, 10);
                                }
                            });
                        } catch (RuntimeException | Error failure) {
                            result.completeExceptionally(failure);
                        }
                    };
                    if (Bukkit.isOwnedByCurrentRegion(target)) move.run();
                    else if (!target.getScheduler().execute(plugin, move, () -> result.complete(false), 1)) {
                        result.complete(false);
                    }
                } catch (RuntimeException | Error failure) {
                    result.completeExceptionally(failure);
                }
            };
            if (Bukkit.isOwnedByCurrentRegion(point)) check.run();
            else Bukkit.getRegionScheduler().execute(plugin, point, check);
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
