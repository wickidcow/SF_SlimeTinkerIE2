package io.github.sefiraat.slimetinker.runnables.event;

import io.github.sefiraat.slimetinker.SlimeTinker;
import io.github.sefiraat.slimetinker.utils.OwnedParticles;
import io.github.sefiraat.slimetinker.utils.OwnedTargets;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import io.github.sefiraat.slimetinker.utils.GeneralUtils;
import io.github.sefiraat.slimetinker.utils.WorldUtils;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
public final class KingsmanSpam {

    private final Player p;
    private int runs;

    public KingsmanSpam(Player p, int runs) {
        this.p = p;
        this.runs = runs;
    }

    public void schedule() {
        p.getScheduler().runAtFixedRate(SlimeTinker.getInstance(), this::run, null, 1, 20);
    }

    private void run(ScheduledTask task) {
        if (!Bukkit.isOwnedByCurrentRegion(p)) {
            throw new IllegalStateException("Kingsman pulse outside player owner");
        }
        if (runs <= 0 || !p.isOnline() || !p.isValid()) {
            task.cancel();
        } else {
            int rnd1 = GeneralUtils.roll(255);
            int rnd2 = GeneralUtils.roll(255);
            int rnd3 = GeneralUtils.roll(255);
            int rnd4 = GeneralUtils.roll(255);
            int rnd5 = GeneralUtils.roll(255);

            Particle.DustOptions d1 = new Particle.DustOptions(Color.fromRGB(rnd1, rnd2, rnd3), 5);
            Particle.DustOptions d2 = new Particle.DustOptions(Color.fromRGB(rnd5, rnd1, rnd2), 5);
            Particle.DustOptions d3 = new Particle.DustOptions(Color.fromRGB(rnd4, rnd5, rnd1), 5);
            Particle.DustOptions d4 = new Particle.DustOptions(Color.fromRGB(rnd3, rnd4, rnd5), 5);
            Particle.DustOptions d5 = new Particle.DustOptions(Color.fromRGB(rnd2, rnd3, rnd4), 5);

            Location l1 = WorldUtils.getRandomLocationInRange(p, 5, 2, 5);
            Location l2 = WorldUtils.getRandomLocationInRange(p, 5, 2, 5);
            Location l3 = WorldUtils.getRandomLocationInRange(p, 5, 2, 5);
            Location l4 = WorldUtils.getRandomLocationInRange(p, 5, 2, 5);
            Location l5 = WorldUtils.getRandomLocationInRange(p, 5, 2, 5);

            OwnedParticles.spawn(Particle.DUST, l1, 30, 3, 3, 3, 1, d1);
            OwnedParticles.spawn(Particle.DUST, l2, 30, 3, 3, 3, 1, d2);
            OwnedParticles.spawn(Particle.DUST, l3, 30, 3, 3, 3, 1, d3);
            OwnedParticles.spawn(Particle.DUST, l4, 30, 3, 3, 3, 1, d4);
            OwnedParticles.spawn(Particle.DUST, l5, 30, 3, 3, 3, 1, d5);

            // Keep the original five damage areas, including overlapping hits,
            // but never pass a foreign live player into an attributed damage call.
            for (Location point : java.util.List.of(l1, l2, l3, l4, l5)) {
                OwnedTargets.forEachCoOwnedAt(p, point, LivingEntity.class, 2, e -> e.damage(2, p));
            }
            if (--runs == 0) task.cancel();
        }
    }
}
