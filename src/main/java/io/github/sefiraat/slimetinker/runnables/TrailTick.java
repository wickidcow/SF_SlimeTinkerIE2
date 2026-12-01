package io.github.sefiraat.slimetinker.runnables;

import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.Player;
import io.github.sefiraat.slimetinker.SlimeTinker;
import org.bukkit.util.Vector;

import javax.annotation.Nonnull;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

public class TrailTick {

    private static final Set<UUID> PLAYERS = ConcurrentHashMap.newKeySet();

    static void visitPlayers(Consumer<Player> schedule) {
        TrailPlayerCleanup.visit(PLAYERS, Bukkit::getPlayer, schedule);
    }

    static void clearPlayers() {
        PLAYERS.clear();
    }

    public void run(Player player) {
        if (!PLAYERS.contains(player.getUniqueId())) return;

        Location location = player.getLocation();
        Vector back = player.getEyeLocation().getDirection().multiply(-1);
        Location backLocation = location.add(back);
        Particle.DustOptions dustOptionsG = new Particle.DustOptions(Color.fromRGB(50, 180, 30), 1);
        Particle.DustOptions dustOptionsW = new Particle.DustOptions(Color.fromRGB(255, 255, 255), 1);
        for (int i = 0; i <= 10; i++) {
            boolean p = ThreadLocalRandom.current().nextBoolean();
            double y = ThreadLocalRandom.current().nextDouble(-1, 1);
            double x = ThreadLocalRandom.current().nextDouble(-0.5, 0.5);
            double z = ThreadLocalRandom.current().nextDouble(-0.5, 0.5);
            Location spawnLocation = backLocation.clone().add(x, y, z);
            Particle.DustOptions dust = p ? dustOptionsG : dustOptionsW;
            Runnable spawn = () -> spawnLocation.getWorld().spawnParticle(Particle.DUST, spawnLocation, 1, dust);
            if (Bukkit.isOwnedByCurrentRegion(spawnLocation)) {
                spawn.run();
            } else {
                Bukkit.getRegionScheduler().execute(SlimeTinker.getInstance(), spawnLocation, spawn);
            }
        }
    }

    public static void addPlayer(@Nonnull Player player) {
        PLAYERS.add(player.getUniqueId());
    }

    public static void removePlayer(@Nonnull Player player) {
        PLAYERS.remove(player.getUniqueId());
    }

}
