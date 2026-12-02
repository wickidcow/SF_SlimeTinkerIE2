package io.github.sefiraat.slimetinker.utils;

import io.github.sefiraat.slimetinker.SlimeTinker;
import org.bukkit.Bukkit;
import org.bukkit.Effect;
import org.bukkit.Location;
import org.bukkit.Particle;

import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Predicate;

/** Route visual effects by their destination, not by the originating player. */
public final class OwnedParticles {

    private OwnedParticles() {}

    public static void spawn(Particle particle, Location location, int count) {
        execute(location, point -> point.getWorld().spawnParticle(particle, point, count));
    }

    public static <T> void spawn(Particle particle, Location location, int count, T data) {
        execute(location, point -> point.getWorld().spawnParticle(particle, point, count, data));
    }

    public static <T> void spawn(Particle particle, Location location, int count,
                                 double offsetX, double offsetY, double offsetZ, double extra, T data) {
        execute(location, point -> point.getWorld().spawnParticle(particle, point, count,
            offsetX, offsetY, offsetZ, extra, data));
    }

    public static <T> void play(Effect effect, Location location, T data) {
        execute(location, point -> point.getWorld().playEffect(point, effect, data));
    }

    public static void lightning(Location location) {
        execute(location, point -> {
            if (OwnedBlocks.accessible(point)) point.getWorld().strikeLightningEffect(point);
        });
    }

    private static void execute(Location location, Consumer<Location> effect) {
        SlimeTinker plugin = SlimeTinker.getInstance();
        dispatch(location, Bukkit::isOwnedByCurrentRegion,
            (point, task) -> Bukkit.getRegionScheduler().execute(plugin, point, task),
            point -> {
                if (!plugin.isEnabled()) return;
                if (!Bukkit.isOwnedByCurrentRegion(point)) {
                    throw new IllegalStateException("Particle executed outside owning region");
                }
                effect.accept(point);
            });
    }

    static void dispatch(Location location, Predicate<Location> owned,
                         BiConsumer<Location, Runnable> scheduler, Consumer<Location> effect) {
        Location snapshot = location.clone();
        if (owned.test(snapshot)) {
            effect.accept(snapshot);
        } else {
            scheduler.accept(snapshot, () -> effect.accept(snapshot));
        }
    }
}
