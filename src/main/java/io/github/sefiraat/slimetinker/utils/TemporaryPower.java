package io.github.sefiraat.slimetinker.utils;

import org.bukkit.Location;
import org.bukkit.Chunk;
import org.bukkit.block.Block;
import org.bukkit.block.data.AnaloguePowerable;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Lightable;
import org.bukkit.block.data.Powerable;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.Objects;

/** Temporary power is shared by overlapping pulses and restored only if unchanged. */
public final class TemporaryPower {
    private TemporaryPower() {}

    private static final long HEARTBEAT_MILLIS = 15_000;
    private static final ConcurrentMap<Location, State<BlockData>> STATES = new ConcurrentHashMap<>();

    public static final class Lease {
        private final Location location;
        private final State<BlockData> state;
        private volatile boolean released;
        private Lease(Location location, State<BlockData> state) {
            this.location = location;
            this.state = state;
        }
        public Location location() { return location.clone(); }
    }

    public static Lease acquire(Location point) {
        if (!OwnedBlocks.accessible(point)) return null;
        Location key = new Location(point.getWorld(), point.getBlockX(), point.getBlockY(), point.getBlockZ());
        TemporaryRecovery.recoverAt(key);
        Block block = key.getBlock();
        BlockData current = block.getBlockData();
        State<BlockData> previous = STATES.get(key);
        if (previous != null && previous.matches(current) && previous.retain()) {
            return new Lease(key, previous);
        }
        if (previous != null) STATES.remove(key, previous);
        BlockData forced = powered(current);
        if (forced == null) return null;
        TemporaryRecovery.Handle recovery = TemporaryRecovery.apply(key, current, forced, HEARTBEAT_MILLIS);
        if (recovery == null) return null;
        State<BlockData> state = new State<>(current, forced, recovery);
        STATES.put(key, state);
        return new Lease(key, state);
    }

    static BlockData powered(BlockData original) {
        BlockData forced = original.clone();
        if (forced instanceof Powerable power) power.setPowered(true);
        else if (forced instanceof AnaloguePowerable power) power.setPower(15);
        else if (forced instanceof Lightable light) light.setLit(true);
        else return null;
        return original.equals(forced) ? null : forced;
    }

    /** Reference bookkeeping is thread safe; recovery mutates only when the loaded block is owned. */
    public static void release(Lease lease) { release(lease, false); }

    /** During unload, release references without touching any block or PDC. */
    public static void releaseDeferred(Lease lease) { release(lease, true); }

    private static void release(Lease lease, boolean deferred) {
        if (lease == null) return;
        Location key = lease.location;
        synchronized (lease) {
            if (lease.released) return;
            lease.released = true;
        }
        State<BlockData> state = lease.state;
        if (STATES.get(key) != state || !state.release()) return;
        if (STATES.remove(key, state)) {
            if (deferred) TemporaryRecovery.deferRestore(state.recovery);
            else TemporaryRecovery.restore(state.recovery);
        }
    }

    /** Called on the block owner while a player's pulse is still active. */
    public static boolean renew(Lease lease) {
        return active(lease) && TemporaryRecovery.renew(lease.state.recovery, HEARTBEAT_MILLIS);
    }

    public static boolean active(Lease lease) {
        return lease != null && !lease.released && STATES.get(lease.location) == lease.state;
    }

    static void recovered(Location location, String generation) {
        State<BlockData> state = STATES.get(location);
        if (state != null && state.recovery != null && state.recovery.generation().equals(generation)) {
            STATES.remove(location, state);
        }
    }

    static void retireChunk(Chunk chunk) {
        var world = chunk.getWorld();
        int x = chunk.getX(), z = chunk.getZ();
        STATES.forEach((point, state) -> {
            if (world.equals(point.getWorld()) && (point.getBlockX() >> 4) == x
                && (point.getBlockZ() >> 4) == z && STATES.remove(point, state)) {
                TemporaryRecovery.deferRestore(state.recovery);
            }
        });
    }

    static void clearMemory() {
        STATES.clear();
    }

    /** Last release and a simultaneous new overlap cannot resurrect a retired generation. */
    static final class State<T> {
        private final T original;
        private final T forced;
        private final TemporaryRecovery.Handle recovery;
        private int references = 1;
        State(T original, T forced) { this(original, forced, null); }
        State(T original, T forced, TemporaryRecovery.Handle recovery) {
            this.original = original;
            this.forced = forced;
            this.recovery = recovery;
        }
        synchronized boolean retain() {
            if (references == 0) return false;
            references++;
            return true;
        }
        synchronized boolean release() {
            if (references == 0) return false;
            return --references == 0;
        }
        boolean matches(T current) { return Objects.equals(forced, current); }
    }
}
