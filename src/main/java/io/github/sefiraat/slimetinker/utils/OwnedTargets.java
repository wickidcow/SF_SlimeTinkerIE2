package io.github.sefiraat.slimetinker.utils;

import io.github.sefiraat.slimetinker.SlimeTinker;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Dispatch independent effects to the target's entity owner. Discovery is a separate concern. */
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
