package io.github.sefiraat.slimetinker.utils;

import io.github.sefiraat.slimetinker.SlimeTinker;
import org.bukkit.Location;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.function.Supplier;

/** Item attraction must not synchronously teleport a foreign-region entity. */
public final class OwnedItemPulls {

    private static final ConcurrentMap<UUID, Object> IN_FLIGHT = new ConcurrentHashMap<>();

    private OwnedItemPulls() {}

    public static void pull(Player source, Item item, double range, Location origin, boolean halfway) {
        Location snapshot = origin.clone();
        OwnedTargets.nearby(source, item, range, target -> pullOwned(target, snapshot, halfway));
    }

    public static void pullOwned(Item target, Location origin, boolean halfway) {
        if (!org.bukkit.Bukkit.isOwnedByCurrentRegion(target)) {
            throw new IllegalStateException("Item attraction outside target owner");
        }
        if (!target.isValid() || !target.getWorld().equals(origin.getWorld())) return;
        Location destination = destination(target.getLocation(), origin, halfway);
        submit(IN_FLIGHT, target.getUniqueId(), () -> target.teleportAsync(destination));
    }

    static Location destination(Location current, Location origin, boolean halfway) {
        if (!halfway) return origin.clone();
        return WorldUtils.getMid(current.getWorld(), current.getX(), current.getY(), current.getZ(),
            origin.getX(), origin.getY(), origin.getZ());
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
                        "Item attraction teleport failed for " + id, failure);
                }
            });
            return true;
        } catch (RuntimeException | Error failure) {
            pending.remove(id, token);
            throw failure;
        }
    }
}
