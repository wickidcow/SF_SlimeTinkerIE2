package io.github.sefiraat.slimetinker.runnables.event;

import io.github.sefiraat.slimetinker.SlimeTinker;
import io.github.sefiraat.slimetinker.utils.OwnedBlocks;
import io.github.sefiraat.slimetinker.utils.TemporaryPower;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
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
    private volatile boolean finished;
    private volatile ScheduledTask timer;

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
        SlimeTinker plugin = SlimeTinker.getInstance();
        if (plugin == null || !plugin.isEnabled()) return;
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
            state.timer = Bukkit.getRegionScheduler().runAtFixedRate(plugin, state.origin, state::check, 100, 100);
        } catch (RuntimeException | Error failure) {
            ACTIVE.remove(state.pulse, state);
            for (TemporaryPower.Lease lease : state.leases) TemporaryPower.release(lease);
            throw failure;
        }
    }

    private void check(ScheduledTask timer) {
        SlimeTinker plugin = SlimeTinker.getInstance();
        if (finished || ACTIVE.get(pulse) != this || plugin == null || !plugin.isEnabled()) {
            timer.cancel();
            return;
        }
        if (!Bukkit.isOwnedByCurrentRegion(origin)) {
            throw new IllegalStateException("Redstone cleanup outside origin owner");
        }
        if (retired.get() || leases.stream().noneMatch(TemporaryPower::active)) {
            finish();
            return;
        }
        for (TemporaryPower.Lease lease : leases) {
            if (!TemporaryPower.active(lease)) continue;
            Location point = lease.location();
            if (OwnedBlocks.accessible(point)) TemporaryPower.renew(lease);
            else Bukkit.getRegionScheduler().execute(plugin, point, () -> {
                if (!finished && plugin.isEnabled()) TemporaryPower.renew(lease);
            });
        }
        if (Bukkit.isOwnedByCurrentRegion(player)) {
            if (!playerNearby()) finish();
            return;
        }
        if (!pending.compareAndSet(false, true)) return;
        Runnable retire = () -> {
            // Retirement can run in critical entity scheduler code: no world access here.
            retired.set(true);
            pending.set(false);
        };
        boolean accepted = player.getScheduler().execute(plugin, () -> {
            try {
                if (!finished && plugin.isEnabled() && !playerNearby()) {
                    Bukkit.getRegionScheduler().execute(plugin, origin, this::finish);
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

    private void finish() { finish(false); }

    private synchronized void finish(boolean deferred) {
        if (finished) return;
        finished = true;
        ScheduledTask current = timer;
        if (current != null) current.cancel();
        ACTIVE.remove(pulse, this);
        for (TemporaryPower.Lease lease : leases) {
            if (deferred) TemporaryPower.releaseDeferred(lease);
            else TemporaryPower.release(lease);
        }
    }

    /** The durable journal supplies recovery after shutdown; no global-thread block mutations occur. */
    public static void shutdown() {
        for (RemovePoweredState state : ACTIVE.values()) {
            state.finished = true;
            ScheduledTask timer = state.timer;
            if (timer != null) timer.cancel();
        }
        ACTIVE.clear();
    }

    /** Retire pulses rooted in a departing chunk without modifying the final save snapshot. */
    public static void unloadChunk(Chunk chunk) {
        for (RemovePoweredState state : ACTIVE.values()) {
            Location point = state.origin;
            if (point.getWorld().getUID().equals(chunk.getWorld().getUID())
                && (point.getBlockX() >> 4) == chunk.getX() && (point.getBlockZ() >> 4) == chunk.getZ()) state.finish(true);
        }
    }
}
