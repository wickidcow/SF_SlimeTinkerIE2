package io.github.sefiraat.slimetinker.runnables;

import io.github.sefiraat.slimetinker.SlimeTinker;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import java.util.function.Consumer;

/** Discover players globally; execute all player state access on entity owners. */
public final class RunnableManager {
    private final SlimeTinker plugin;
    private final PendingPlayerTicks effects = new PendingPlayerTicks();
    private final PendingPlayerTicks trails = new PendingPlayerTicks();
    private final ScheduledTask effectTask;
    private final ScheduledTask trailTask;
    private final ScheduledTask firstTask;

    public RunnableManager() {
        plugin = SlimeTinker.getInstance();
        EffectTick effect = new EffectTick();
        ArmourRemove armour = new ArmourRemove();
        TrailTick trail = new TrailTick();
        effectTask = Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin, task -> {
            for (Player player : plugin.getServer().getOnlinePlayers()) {
                dispatch(player, effects, owned -> {
                    try {
                        effect.run(owned);
                    } finally {
                        armour.run(owned);
                    }
                });
            }
        }, 1, SlimeTinker.RUNNABLE_TICK_RATE);
        trailTask = Bukkit.getGlobalRegionScheduler().runAtFixedRate(plugin,
            task -> TrailTick.visitPlayers(player -> dispatch(player, trails, trail::run)), 1, 5);
        firstTask = Bukkit.getGlobalRegionScheduler().runDelayed(plugin,
            task -> new FirstTick().run(), 1);
    }

    private void dispatch(Player player, PendingPlayerTicks pending, Consumer<Player> action) {
        pending.submit(player.getUniqueId(),
            (run, retire) -> player.getScheduler().execute(plugin, run, retire, 1),
            () -> {
                if (!plugin.isEnabled()) return;
                if (!Bukkit.isOwnedByCurrentRegion(player)) {
                    throw new IllegalStateException("Player tick executed outside owning region");
                }
                action.accept(player);
            });
    }

    public void stop() {
        effectTask.cancel();
        trailTask.cancel();
        firstTask.cancel();
        effects.clear();
        trails.clear();
        TrailTick.clearPlayers();
    }
}
