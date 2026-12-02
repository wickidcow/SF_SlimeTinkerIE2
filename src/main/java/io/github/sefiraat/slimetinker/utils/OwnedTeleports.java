package io.github.sefiraat.slimetinker.utils;

import io.github.sefiraat.slimetinker.SlimeTinker;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityTeleportEvent;
import org.bukkit.event.player.PlayerTeleportEvent;

import java.util.concurrent.CompletableFuture;

/** Preserves cancellation on Folia, whose async teleport path omits Bukkit teleport events. */
final class OwnedTeleports {
    private static final boolean FOLIA = folia();

    private OwnedTeleports() {}

    static CompletableFuture<Boolean> move(Entity entity, Location requested) {
        return move(entity, requested, false);
    }

    /** Fixed destinations are used for paired moves and prechecked empty blocks. */
    static CompletableFuture<Boolean> move(Entity entity, Location requested, boolean fixedDestination) {
        if (!Bukkit.isOwnedByCurrentRegion(entity) || !OwnedItemPulls.available(entity)
            || requested == null || requested.getWorld() == null || !OwnedItemPulls.finite(requested)) {
            return CompletableFuture.completedFuture(false);
        }
        Location destination = requested.clone();
        if (!FOLIA) return entity.teleportAsync(destination);
        SlimeTinker plugin = SlimeTinker.getInstance();
        if (plugin == null || !plugin.isEnabled()) return CompletableFuture.completedFuture(false);
        Location original = entity.getLocation();
        boolean cancelled;
        if (entity instanceof Player player) {
            PlayerTeleportEvent event = new PlayerTeleportEvent(player, original.clone(), destination,
                PlayerTeleportEvent.TeleportCause.PLUGIN);
            Bukkit.getPluginManager().callEvent(event);
            cancelled = event.isCancelled();
            destination = event.getTo();
        } else {
            EntityTeleportEvent event = new EntityTeleportEvent(entity, original.clone(), destination);
            Bukkit.getPluginManager().callEvent(event);
            cancelled = event.isCancelled();
            destination = event.getTo();
        }
        // An event listener can remove, move or detach the actor, or disable us.
        // Check ownership again before any subsequent entity-state read.
        if (cancelled || !plugin.isEnabled() || destination == null || destination.getWorld() == null
            || !OwnedItemPulls.finite(destination) || (fixedDestination && !requested.equals(destination))
            || !Bukkit.isOwnedByCurrentRegion(entity) || !OwnedItemPulls.available(entity)
            || !original.equals(entity.getLocation())) {
            return CompletableFuture.completedFuture(false);
        }
        return entity.teleportAsync(destination.clone());
    }

    private static boolean folia() {
        try {
            Class.forName("io.papermc.paper.threadedregions.RegionizedServer", false, OwnedTeleports.class.getClassLoader());
            return true;
        } catch (ClassNotFoundException ignored) {
            return false;
        }
    }
}
