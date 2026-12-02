package io.github.sefiraat.slimetinker.utils;

import io.github.thebusybiscuit.slimefun4.implementation.Slimefun;
import io.github.thebusybiscuit.slimefun4.libraries.dough.protection.Interaction;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.entity.Entity;

import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/**
 * Fail closed when live-player protection and the destination block cannot both
 * be accessed on this owner. Provider-specific remote checks require separate proof.
 */
public final class OwnedBlocks {

    private OwnedBlocks() {}

    public static boolean accessible(Location point) {
        World world = point.getWorld();
        return world != null
            && point.getBlockY() >= world.getMinHeight()
            && point.getBlockY() < world.getMaxHeight()
            && Bukkit.isOwnedByCurrentRegion(point)
            && world.isChunkLoaded(point.getBlockX() >> 4, point.getBlockZ() >> 4);
    }

    /**
     * Preflight the complete block-iterator window before Bukkit traverses a ray.
     * BlockIterator rounds to grid planes and can visit blocks beyond the exact
     * geometric endpoint, so the endpoint rectangle alone is not sufficient.
     */
    public static boolean loadedRayWindow(Location start, Location end) {
        World world = start.getWorld();
        if (world == null || !world.equals(end.getWorld())
            || !OwnedItemPulls.finite(start) || !OwnedItemPulls.finite(end)) return false;
        RayWindow window = RayWindow.covering(start, end);
        int minX = window.minX();
        int maxX = window.maxX();
        int minZ = window.minZ();
        int maxZ = window.maxZ();
        if (!Bukkit.isOwnedByCurrentRegion(world, minX, minZ, maxX, maxZ)) return false;
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                if (!world.isChunkLoaded(x, z)) return false;
            }
        }
        return true;
    }

    record RayWindow(int minX, int minZ, int maxX, int maxZ) {
        static RayWindow covering(Location start, Location end) {
            // Two blocks include the rounded final plane and secondary steps.
            return new RayWindow(
                (Math.min(start.getBlockX(), end.getBlockX()) - 2) >> 4,
                (Math.min(start.getBlockZ(), end.getBlockZ()) - 2) >> 4,
                (Math.max(start.getBlockX(), end.getBlockX()) + 2) >> 4,
                (Math.max(start.getBlockZ(), end.getBlockZ()) + 2) >> 4);
        }
    }

    public static boolean canTrace(Player player, int distance) {
        if (!Bukkit.isOwnedByCurrentRegion(player) || distance < 1 || distance > 100) return false;
        Location eye = player.getEyeLocation();
        Location end = eye.clone().add(eye.getDirection().multiply(distance));
        return loadedRayWindow(eye, end);
    }

    public static boolean allowed(Player player, Location point, Interaction interaction) {
        return guarded(() -> Bukkit.isOwnedByCurrentRegion(player) && accessible(point),
            () -> Slimefun.getProtectionManager().hasPermission(player, point.getBlock(), interaction));
    }

    public static boolean allowedEntity(Player player, Entity target, Interaction interaction, boolean offlineLookup) {
        return guarded(() -> Bukkit.isOwnedByCurrentRegion(player) && Bukkit.isOwnedByCurrentRegion(target)
                && target.isValid() && player.getWorld().equals(target.getWorld()) && accessible(target.getLocation()),
            () -> offlineLookup
                ? Slimefun.getProtectionManager().hasPermission(Bukkit.getOfflinePlayer(player.getUniqueId()), target.getLocation(), interaction)
                : Slimefun.getProtectionManager().hasPermission(player, target.getLocation(), interaction));
    }

    static boolean guarded(BooleanSupplier ownership, BooleanSupplier permission) {
        try {
            return ownership.getAsBoolean() && permission.getAsBoolean();
        } catch (RuntimeException | LinkageError failure) {
            // Never perform an unprotected write because a provider or owner check failed.
            return false;
        }
    }

    public static boolean allAllowed(List<Location> points, Predicate<Location> permission) {
        for (Location point : points) {
            if (!permission.test(point)) return false;
        }
        return true;
    }

    public static List<Location> redstoneArea(Location point) {
        return List.of(point.clone(), point.clone().add(0, 0, -1),
            point.clone().add(0, 0, 1), point.clone().add(1, 0, 0),
            point.clone().add(-1, 0, 0), point.clone().add(0, -1, 0),
            point.clone().add(0, 1, 0));
    }

    public static Location randomNonAir(Location origin, int x, int y, int z) {
        // Match the previous 49 attempts, but do not read an unowned or unloaded block.
        for (int attempt = 1; attempt < 50; attempt++) {
            ThreadLocalRandom random = ThreadLocalRandom.current();
            Location point = origin.clone().add(random.nextInt(-x, x + 1),
                random.nextInt(-y, y + 1), random.nextInt(-z, z + 1));
            if (accessible(point) && point.getBlock().getType() != Material.AIR) return point;
        }
        return null;
    }
}
