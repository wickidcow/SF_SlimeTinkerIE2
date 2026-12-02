package io.github.sefiraat.slimetinker.utils;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.Objects;

/** Temporary power is shared by overlapping pulses and restored only if unchanged. */
public final class TemporaryPower {
    private TemporaryPower() {}

    private static final ConcurrentMap<Location, State<BlockData>> STATES = new ConcurrentHashMap<>();

    public static final class Lease {
        private final Location location;
        private final State<BlockData> state;
        private boolean released;
        private Lease(Location location, State<BlockData> state) {
            this.location = location;
            this.state = state;
        }
        public Location location() { return location.clone(); }
    }

    public static Lease acquire(Location point) {
        if (!OwnedBlocks.accessible(point)) return null;
        Location key = new Location(point.getWorld(), point.getBlockX(), point.getBlockY(), point.getBlockZ());
        Block block = key.getBlock();
        BlockData current = block.getBlockData();
        State<BlockData> previous = STATES.get(key);
        if (previous != null && previous.matches(current) && TemporaryBlocks.current(previous.lease)) {
            previous.retain();
            return new Lease(key, previous);
        }
        if (previous != null && STATES.remove(key, previous)) {
            // Retire the superseded exact receipt even if a different powerable
            // block has replaced the old one. Re-read after conditional recovery.
            TemporaryBlocks.release(previous.lease);
            current = block.getBlockData();
        }
        BlockData forced = TemporaryBlocks.powered(current);
        if (forced == null) return null;
        TemporaryBlocks.Lease recovery = TemporaryBlocks.apply(block, forced);
        if (recovery == null) return null;
        State<BlockData> state = new State<>(current, forced);
        state.lease = recovery;
        STATES.put(key, state);
        return new Lease(key, state);
    }

    public static void release(Lease lease) {
        Location key = lease.location;
        if (!Bukkit.isOwnedByCurrentRegion(key)) throw new IllegalStateException("Power restore outside block owner");
        if (lease.released) return;
        lease.released = true;
        State<BlockData> state = lease.state;
        if (STATES.get(key) != state || !state.release()) return;
        STATES.remove(key, state);
        TemporaryBlocks.release(state.lease);
    }

    /** Mutable only on the corresponding block region. */
    static final class State<T> {
        private final T original;
        private final T forced;
        private int references = 1;
        private TemporaryBlocks.Lease lease;
        State(T original, T forced) { this.original = original; this.forced = forced; }
        void retain() { references++; }
        boolean release() { return --references == 0; }
        boolean matches(T current) { return Objects.equals(forced, current); }
    }
}
