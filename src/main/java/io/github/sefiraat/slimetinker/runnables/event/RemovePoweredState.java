package io.github.sefiraat.slimetinker.runnables.event;

import io.github.sefiraat.slimetinker.SlimeTinker;
import io.github.sefiraat.slimetinker.utils.BlockUtils;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

import java.util.concurrent.atomic.AtomicBoolean;

/** Remove temporary redstone power without querying foreign entities or writing foreign blocks. */
public final class RemovePoweredState {

    private static final BlockFace[] NEIGHBORS = {
        BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST, BlockFace.DOWN, BlockFace.UP
    };
    private final Location origin;
    private final Player player;
    private final BoundingBox search;
    private final AtomicBoolean pending = new AtomicBoolean();
    private final AtomicBoolean retired = new AtomicBoolean();
    private boolean finished; // origin region only

    public RemovePoweredState(Block block, Player player) {
        this.origin = block.getLocation();
        this.player = player;
        this.search = new BoundingBox(origin.getX() - 1, origin.getY() - 1, origin.getZ() - 1,
            origin.getX() + 1, origin.getY() + 1, origin.getZ() + 1);
    }

    public void schedule() {
        SlimeTinker plugin = SlimeTinker.getInstance();
        Bukkit.getRegionScheduler().runAtFixedRate(plugin, origin, this::check, 100, 100);
    }

    private void check(ScheduledTask timer) {
        if (!Bukkit.isOwnedByCurrentRegion(origin)) {
            throw new IllegalStateException("Redstone cleanup outside origin owner");
        }
        if (finished) {
            timer.cancel();
            return;
        }
        if (retired.get()) {
            finish(timer);
            return;
        }
        if (Bukkit.isOwnedByCurrentRegion(player)) {
            if (!playerNearby()) finish(timer);
            return;
        }
        if (!pending.compareAndSet(false, true)) return;
        SlimeTinker plugin = SlimeTinker.getInstance();
        Runnable retire = () -> {
            // Retirement can run in critical entity scheduler code: no world access here.
            retired.set(true);
            pending.set(false);
        };
        boolean accepted = player.getScheduler().execute(plugin, () -> {
            try {
                if (plugin.isEnabled() && !playerNearby()) {
                    Bukkit.getRegionScheduler().execute(plugin, origin, () -> finish(timer));
                }
            } finally {
                pending.set(false);
            }
        }, retire, 1);
        if (!accepted) retire.run();
    }

    private boolean playerNearby() {
        if (!Bukkit.isOwnedByCurrentRegion(player)) {
            throw new IllegalStateException("Redstone proximity check outside player owner");
        }
        return player.isOnline() && player.isValid()
            && inRange(player.getWorld().equals(origin.getWorld()), player.getBoundingBox(), search);
    }

    static boolean inRange(boolean sameWorld, BoundingBox playerBounds, BoundingBox searchBounds) {
        return sameWorld && searchBounds.overlaps(playerBounds);
    }

    private void finish(ScheduledTask timer) {
        if (!Bukkit.isOwnedByCurrentRegion(origin)) {
            throw new IllegalStateException("Redstone restoration outside origin owner");
        }
        if (finished) return;
        finished = true;
        timer.cancel();
        SlimeTinker plugin = SlimeTinker.getInstance();
        unPower(origin, plugin);
        for (BlockFace face : NEIGHBORS) {
            unPower(origin.clone().add(face.getModX(), face.getModY(), face.getModZ()), plugin);
        }
    }

    private static void unPower(Location point, SlimeTinker plugin) {
        Runnable action = () -> {
            if (!plugin.isEnabled()) return;
            if (!Bukkit.isOwnedByCurrentRegion(point)) {
                throw new IllegalStateException("Redstone block outside owning region");
            }
            BlockUtils.fakeUnPower(point.getBlock());
        };
        if (Bukkit.isOwnedByCurrentRegion(point)) action.run();
        else Bukkit.getRegionScheduler().execute(plugin, point, action);
    }
}
