package io.github.sefiraat.slimetinker.utils;

import io.github.sefiraat.slimetinker.SlimeTinker;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Dispatch independent effects and bounded nearby discovery on the appropriate owners. */
public final class OwnedTargets {

    private OwnedTargets() {}

    public static <T extends Entity> void nearby(Player source, T target, double range, Consumer<T> effect) {
        if (!Bukkit.isOwnedByCurrentRegion(source)) {
            throw new IllegalStateException("Trait source outside owning region");
        }
        SlimeTinker plugin = SlimeTinker.getInstance();
        World world = source.getWorld();
        BoundingBox bounds = source.getBoundingBox().expand(range);
        Runnable apply = () -> {
            if (!plugin.isEnabled()) return;
            if (!Bukkit.isOwnedByCurrentRegion(target)) {
                throw new IllegalStateException("Trait target outside owning region");
            }
            effect.accept(target);
        };
        // Do not capture or inspect the source player in the foreign callback.
        dispatch(Bukkit.isOwnedByCurrentRegion(target),
            action -> target.getScheduler().execute(plugin, action, null, 1),
            () -> {
                if (!Bukkit.isOwnedByCurrentRegion(target)) {
                    throw new IllegalStateException("Trait target outside owning region");
                }
                return target.isValid() && target.getWorld().equals(world)
                    && target.getBoundingBox().overlaps(bounds);
            }, apply);
    }

    /**
     * The ordinary entity query stays synchronous when its entire chunk window is owned.
     * Otherwise scan loaded chunks individually on their owners; never wait for a foreign region.
     * Effects must capture only immutable source snapshots, not source inventory or entity state.
     */
    public static <T extends Entity> void forEachNearby(Player source, Class<T> type, double range, Consumer<T> effect) {
        if (!Bukkit.isOwnedByCurrentRegion(source)) {
            throw new IllegalStateException("Nearby discovery outside source owner");
        }
        discover(source, type, source.getBoundingBox().expand(range), range, effect);
    }

    /** Preserve the location-centered search of gravity traits, rather than expanding the player box. */
    public static <T extends Entity> void forEachNearbyAt(Player source, Class<T> type, double range, Consumer<T> effect) {
        if (!Bukkit.isOwnedByCurrentRegion(source)) {
            throw new IllegalStateException("Nearby discovery outside source owner");
        }
        Location center = source.getLocation();
        BoundingBox bounds = new BoundingBox(center.getX() - range, center.getY() - range, center.getZ() - range,
            center.getX() + range, center.getY() + range, center.getZ() + range);
        discover(source, type, bounds, null, effect);
    }

    /**
     * Synchronous subset for effects requiring the live source (attributed damage or
     * inventory mutation). Never schedule the source-dependent callback on a foreign
     * owner. Separate calls intentionally retain separate hits.
     */
    public static <T extends Entity> void forEachCoOwnedAt(Player source, Location center, Class<T> type,
                                                         double range, Consumer<T> effect) {
        if (!Bukkit.isOwnedByCurrentRegion(source)) {
            throw new IllegalStateException("Combat discovery outside source owner");
        }
        World world = source.getWorld();
        if (!world.equals(center.getWorld())) return;
        BoundingBox bounds = new BoundingBox(center.getX() - range, center.getY() - range, center.getZ() - range,
            center.getX() + range, center.getY() + range, center.getZ() + range);
        forEachCoOwnedBounds(source, type, bounds, effect);
    }

    public static <T extends Entity> void forEachCoOwned(Player source, Class<T> type,
                                                       double range, Consumer<T> effect) {
        if (!Bukkit.isOwnedByCurrentRegion(source)) {
            throw new IllegalStateException("Combat discovery outside source owner");
        }
        forEachCoOwnedBounds(source, type, source.getBoundingBox().expand(range), effect);
    }

    private static <T extends Entity> void forEachCoOwnedBounds(Player source, Class<T> type,
                                                              BoundingBox bounds, Consumer<T> effect) {
        World world = source.getWorld();
        UUID sourceId = source.getUniqueId();
        ChunkWindow window = ChunkWindow.covering(bounds);
        Set<UUID> seen = new java.util.HashSet<>();
        Consumer<Entity> visit = entity -> {
            if (!type.isInstance(entity) || !Bukkit.isOwnedByCurrentRegion(source)
                || !Bukkit.isOwnedByCurrentRegion(entity)) return;
            UUID id = entity.getUniqueId();
            if (!sourceId.equals(id) && entity.isValid() && world.equals(entity.getWorld())
                && bounds.overlaps(entity.getBoundingBox()) && seen.add(id)) {
                effect.accept(type.cast(entity));
            }
        };
        if (Bukkit.isOwnedByCurrentRegion(world, window.minX(), window.minZ(), window.maxX(), window.maxZ())) {
            for (Entity entity : world.getNearbyEntities(bounds)) visit.accept(entity);
        } else {
            for (int x = window.minX(); x <= window.maxX(); x++) {
                for (int z = window.minZ(); z <= window.maxZ(); z++) {
                    if (!Bukkit.isOwnedByCurrentRegion(world, x, z) || !world.isChunkLoaded(x, z)) continue;
                    Chunk chunk = world.getChunkAt(x, z);
                    if (!chunk.isEntitiesLoaded()) continue;
                    for (Entity entity : chunk.getEntities()) visit.accept(entity);
                }
            }
        }
    }

    private static <T extends Entity> void discover(Player source, Class<T> type, BoundingBox bounds,
                                                     Double entityRange, Consumer<T> effect) {
        World world = source.getWorld();
        UUID sourceId = source.getUniqueId();
        ChunkWindow window = ChunkWindow.covering(bounds);
        SlimeTinker plugin = SlimeTinker.getInstance();
        if (Bukkit.isOwnedByCurrentRegion(world, window.minX(), window.minZ(), window.maxX(), window.maxZ())) {
            if (entityRange != null) {
                for (Entity entity : source.getNearbyEntities(entityRange, entityRange, entityRange)) {
                    if (type.isInstance(entity)) nearby(source, type.cast(entity), entityRange, effect);
                }
            } else {
                for (Entity entity : world.getNearbyEntities(bounds)) {
                    if (!type.isInstance(entity)) continue;
                    T target = type.cast(entity);
                    Runnable apply = () -> {
                        if (!plugin.isEnabled()) return;
                        if (!Bukkit.isOwnedByCurrentRegion(target)) {
                            throw new IllegalStateException("Gravity target outside owner");
                        }
                        if (!sourceId.equals(target.getUniqueId()) && target.isValid()
                            && world.equals(target.getWorld()) && bounds.overlaps(target.getBoundingBox())) {
                            effect.accept(target);
                        }
                    };
                    if (Bukkit.isOwnedByCurrentRegion(target)) apply.run();
                    else target.getScheduler().execute(plugin, apply, null, 1);
                }
            }
            return;
        }
        Set<UUID> seen = ConcurrentHashMap.newKeySet();
        for (int x = window.minX(); x <= window.maxX(); x++) {
            for (int z = window.minZ(); z <= window.maxZ(); z++) {
                final int cx = x;
                final int cz = z;
                if (!world.isChunkLoaded(cx, cz)) continue;
                Runnable scan = () -> {
                    if (!plugin.isEnabled()) return;
                    if (!Bukkit.isOwnedByCurrentRegion(world, cx, cz)) {
                        throw new IllegalStateException("Nearby discovery outside chunk owner");
                    }
                    if (!world.isChunkLoaded(cx, cz)) return;
                    Chunk chunk = world.getChunkAt(cx, cz);
                    if (!chunk.isEntitiesLoaded()) return;
                    for (Entity entity : chunk.getEntities()) {
                        if (!type.isInstance(entity)) continue;
                        T target = type.cast(entity);
                        Runnable apply = () -> {
                            if (!plugin.isEnabled()) return;
                            if (!Bukkit.isOwnedByCurrentRegion(target)) {
                                throw new IllegalStateException("Nearby effect outside target owner");
                            }
                            UUID id = target.getUniqueId();
                            if (!sourceId.equals(id) && target.isValid()
                                && world.equals(target.getWorld()) && bounds.overlaps(target.getBoundingBox())
                                && seen.add(id)) effect.accept(target);
                        };
                        if (Bukkit.isOwnedByCurrentRegion(target)) apply.run();
                        else target.getScheduler().execute(plugin, apply, null, 1);
                    }
                };
                if (Bukkit.isOwnedByCurrentRegion(world, cx, cz)) scan.run();
                else Bukkit.getRegionScheduler().execute(plugin, world, cx, cz, scan);
            }
        }
    }

    record ChunkWindow(int minX, int minZ, int maxX, int maxZ) {
        static ChunkWindow covering(BoundingBox bounds) {
            // Include one adjacent chunk for entities whose bounding box crosses a chunk edge.
            return new ChunkWindow(chunk(bounds.getMinX()) - 1, chunk(bounds.getMinZ()) - 1,
                chunk(bounds.getMaxX()) + 1, chunk(bounds.getMaxZ()) + 1);
        }

        private static int chunk(double coordinate) {
            return (int) Math.floor(coordinate / 16.0);
        }
    }

    static void dispatch(boolean owned, Consumer<Runnable> scheduler, BooleanSupplier stillNearby, Runnable action) {
        if (owned) {
            action.run();
        } else {
            scheduler.accept(() -> {
                if (stillNearby.getAsBoolean()) action.run();
            });
        }
    }
}
