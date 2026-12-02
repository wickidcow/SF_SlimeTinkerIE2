package io.github.sefiraat.slimetinker.runnables.event;

import io.github.sefiraat.slimetinker.SlimeTinker;
import io.github.sefiraat.slimetinker.utils.TemporaryPower;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.util.BoundingBox;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.concurrent.atomic.AtomicBoolean;

/** Remove temporary redstone power without querying foreign entities or writing foreign blocks. */
public final class RemovePoweredState {

    private record Pulse(Location origin, UUID player) {}
    private static final ConcurrentMap<Pulse, RemovePoweredState> ACTIVE = new ConcurrentHashMap<>();
    private final Pulse pulse;
    private final List<TemporaryPower.Lease> leases = new ArrayList<>();
    private final Location origin;
    private final Player player;
    private final BoundingBox search;
    private final AtomicBoolean pending = new AtomicBoolean();
    private final AtomicBoolean retired = new AtomicBoolean();
    private boolean finished; // origin region only

    private RemovePoweredState(Block block, Player player) {
        this.origin = block.getLocation();
        this.player = player;
        this.pulse = new Pulse(origin, player.getUniqueId());
        this.search = new BoundingBox(origin.getX() - 1, origin.getY() - 1, origin.getZ() - 1,
            origin.getX() + 1, origin.getY() + 1, origin.getZ() + 1);
    }

    public static void power(Block origin, Player player, List<Location> area) {
        if (!Bukkit.isOwnedByCurrentRegion(player) || !Bukkit.isOwnedByCurrentRegion(origin.getLocation())) {
            throw new IllegalStateException("Redstone pulse outside owner");
        }
        RemovePoweredState state = new RemovePoweredState(origin, player);
        if (ACTIVE.putIfAbsent(state.pulse, state) != null) return;
        try {
            for (Location point : area) {
                TemporaryPower.Lease lease = TemporaryPower.acquire(point);
                if (lease != null) state.leases.add(lease);
            }
            if (state.leases.isEmpty()) {
                ACTIVE.remove(state.pulse, state);
                return;
            }
            Bukkit.getRegionScheduler().runAtFixedRate(SlimeTinker.getInstance(), state.origin, state::check, 100, 100);
        } catch (RuntimeException | Error failure) {
            ACTIVE.remove(state.pulse, state);
            for (TemporaryPower.Lease lease : state.leases) TemporaryPower.release(lease);
            throw failure;
        }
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
        ACTIVE.remove(pulse, this);
        SlimeTinker plugin = SlimeTinker.getInstance();
        for (TemporaryPower.Lease lease : leases) {
            Location point = lease.location();
            Runnable action = () -> {
                if (plugin.isEnabled()) TemporaryPower.release(lease);
            };
            if (Bukkit.isOwnedByCurrentRegion(point)) action.run();
            else Bukkit.getRegionScheduler().execute(plugin, point, action);
        }
    }
}
