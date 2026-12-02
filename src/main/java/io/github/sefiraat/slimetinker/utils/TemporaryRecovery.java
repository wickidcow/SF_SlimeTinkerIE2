package io.github.sefiraat.slimetinker.utils;

import io.github.sefiraat.slimetinker.runnables.event.RemovePoweredState;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Wolf;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.BlockMultiPlaceEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

/** Owner-local journals recover temporary effects without loading chunks or replacing changed blocks. */
public final class TemporaryRecovery implements Listener {
    private static final String BLOCK_PREFIX = "temporary_block_v1_";
    private static volatile TemporaryRecovery instance;

    private final JavaPlugin plugin;
    private final String session = UUID.randomUUID().toString();
    private final ConcurrentMap<ChunkKey, ScheduledTask> watchers = new ConcurrentHashMap<>();
    private final Set<RestoreRequest> requested = ConcurrentHashMap.newKeySet();
    private final ConcurrentMap<UUID, WolfWatch> wolves = new ConcurrentHashMap<>();
    private final Set<String> reported = ConcurrentHashMap.newKeySet();
    private final NamespacedKey originalKey;
    private final NamespacedKey appliedKey;
    private final NamespacedKey generationKey;
    private final NamespacedKey sessionKey;
    private final NamespacedKey expiresKey;
    private final NamespacedKey xKey;
    private final NamespacedKey yKey;
    private final NamespacedKey zKey;
    private final NamespacedKey wolfKey;
    private final NamespacedKey entityKey;

    private TemporaryRecovery(JavaPlugin plugin) {
        this.plugin = plugin;
        originalKey = new NamespacedKey(plugin, "original");
        appliedKey = new NamespacedKey(plugin, "applied");
        generationKey = new NamespacedKey(plugin, "generation");
        sessionKey = new NamespacedKey(plugin, "session");
        expiresKey = new NamespacedKey(plugin, "expires");
        xKey = new NamespacedKey(plugin, "x");
        yKey = new NamespacedKey(plugin, "y");
        zKey = new NamespacedKey(plugin, "z");
        wolfKey = new NamespacedKey(plugin, "temporary_wolf_v1");
        entityKey = new NamespacedKey(plugin, "entity");
    }

    /** Registers recovery before gameplay starts, then visits already-loaded chunks on their owners. */
    public static void start(JavaPlugin plugin) {
        if (instance != null) throw new IllegalStateException("Temporary recovery already started");
        TemporaryRecovery recovery = new TemporaryRecovery(plugin);
        instance = recovery;
        Bukkit.getPluginManager().registerEvents(recovery, plugin);
        Bukkit.getGlobalRegionScheduler().runDelayed(plugin, task -> {
            if (instance != recovery || !plugin.isEnabled()) return;
            for (World world : Bukkit.getWorlds()) {
                for (Chunk chunk : world.getLoadedChunks()) recovery.visit(chunk);
            }
        }, 1);
    }

    /** Cancels in-memory work; chunk/entity journals remain for the next enable or server start. */
    public static void stop() {
        TemporaryRecovery recovery = instance;
        instance = null;
        RemovePoweredState.shutdown();
        TemporaryPower.clearMemory();
        if (recovery == null) return;
        HandlerList.unregisterAll(recovery);
        for (ScheduledTask task : recovery.watchers.values()) task.cancel();
        for (WolfWatch watch : recovery.wolves.values()) watch.cancel();
        recovery.watchers.clear();
        recovery.wolves.clear();
        recovery.requested.clear();
    }

    public static final class Handle {
        private final Location location;
        private final String generation;

        private Handle(Location location, String generation) {
            this.location = location.clone();
            this.generation = generation;
        }

        public Location location() { return location.clone(); }
        String generation() { return generation; }
    }

    /** Journals the exact original before applying a temporary state. The caller must own the loaded block. */
    public static Handle apply(Location point, BlockData expected, BlockData applied, long lifetimeMillis) {
        TemporaryRecovery recovery = instance;
        if (recovery == null || !recovery.plugin.isEnabled() || !OwnedBlocks.accessible(point)
            || lifetimeMillis <= 0 || !allowedTransition(expected, applied)) return null;
        Block block = point.getBlock();
        if (!block.getBlockData().equals(expected)) return null;
        Chunk chunk = block.getChunk();
        NamespacedKey key = recovery.blockKey(point);
        // A live journal must be explicitly recovered or released, never silently overwritten.
        if (chunk.getPersistentDataContainer().has(key)) return null;
        String generation = UUID.randomUUID().toString();
        SavedBlock saved = new SavedBlock(expected.getAsString(), applied.getAsString(), generation,
            recovery.session, Math.addExact(System.currentTimeMillis(), lifetimeMillis));
        recovery.write(chunk, key, point, saved);
        recovery.watch(chunk);
        block.setBlockData(applied);
        return new Handle(block.getLocation(), generation);
    }

    /** Restores an expired or previous-session record at a loaded owned location before a new effect. */
    public static void recoverAt(Location point) {
        TemporaryRecovery recovery = instance;
        if (recovery != null && OwnedBlocks.accessible(point)) {
            recovery.restore(point.getChunk(), recovery.blockKey(point), false, null);
        }
    }

    /** Queue recovery without reading or changing any world state, including during chunk unload. */
    static void deferRestore(Handle handle) {
        TemporaryRecovery recovery = instance;
        if (recovery != null && handle != null) {
            recovery.requested.add(new RestoreRequest(BlockKey.of(handle.location), handle.generation));
        }
    }

    /** An unloaded record is retained and restored on a later owner load; a stale handle cannot release a new effect. */
    public static void restore(Handle handle) {
        if (handle == null) return;
        TemporaryRecovery recovery = instance;
        if (recovery == null) return;
        Location point = handle.location;
        RestoreRequest request = new RestoreRequest(BlockKey.of(point), handle.generation);
        recovery.requested.add(request);
        if (OwnedBlocks.accessible(point)) {
            Chunk chunk = point.getChunk();
            NamespacedKey key = recovery.blockKey(point);
            recovery.restore(chunk, key, true, handle.generation);
            SavedBlock current = recovery.read(chunk, key);
            if (!chunk.getPersistentDataContainer().has(key)
                || current != null && !current.generation.equals(handle.generation)) recovery.requested.remove(request);
        }
    }

    /** Keeps a still-active pulse from expiring while its player remains nearby. */
    public static boolean renew(Handle handle, long lifetimeMillis) {
        TemporaryRecovery recovery = instance;
        if (recovery == null || handle == null || lifetimeMillis <= 0 || !OwnedBlocks.accessible(handle.location)) return false;
        Chunk chunk = handle.location.getChunk();
        NamespacedKey key = recovery.blockKey(handle.location);
        SavedBlock saved = recovery.read(chunk, key);
        if (saved == null || !saved.generation.equals(handle.generation)) return false;
        if (!handle.location.getBlock().getBlockData().getAsString().equals(saved.applied)) {
            recovery.restore(chunk, key, true, handle.generation);
            return false;
        }
        recovery.write(chunk, key, handle.location, new SavedBlock(saved.original, saved.applied,
            saved.generation, saved.session, Math.addExact(System.currentTimeMillis(), lifetimeMillis)));
        return true;
    }

    /** Marks only a newly created temporary wolf and schedules removal on that entity's owner. */
    public static void expireWolf(Wolf wolf, long delayTicks) {
        TemporaryRecovery recovery = current();
        if (!Bukkit.isOwnedByCurrentRegion(wolf)) throw new IllegalStateException("Temporary wolf outside owner");
        if (delayTicks <= 0) throw new IllegalArgumentException("Wolf lifetime must be positive");
        PersistentDataContainer tag = wolf.getPersistentDataContainer().getAdapterContext().newPersistentDataContainer();
        tag.set(recovery.generationKey, PersistentDataType.STRING, UUID.randomUUID().toString());
        tag.set(recovery.entityKey, PersistentDataType.STRING, wolf.getUniqueId().toString());
        tag.set(recovery.sessionKey, PersistentDataType.STRING, recovery.session);
        tag.set(recovery.expiresKey, PersistentDataType.LONG,
            Math.addExact(System.currentTimeMillis(), Math.multiplyExact(delayTicks, 50L)));
        wolf.getPersistentDataContainer().set(recovery.wolfKey, PersistentDataType.TAG_CONTAINER, tag);
        // A spawn callback can run before the entity becomes valid; always inspect on its next owner tick.
        wolf.getScheduler().execute(recovery.plugin, () -> recovery.inspectWolf(wolf), null, 1);
    }

    /** Rechecks an existing tag without assigning temporary ownership to an unrelated wolf. */
    public static void recoverWolf(Wolf wolf) {
        TemporaryRecovery recovery = instance;
        if (recovery != null) recovery.inspectWolf(wolf);
    }

    @EventHandler
    public void onChunkLoad(ChunkLoadEvent event) { visit(event.getChunk()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChunkUnload(ChunkUnloadEvent event) {
        if (!plugin.isEnabled() || instance != this) return;
        Chunk chunk = event.getChunk();
        if (!Bukkit.isOwnedByCurrentRegion(chunk.getWorld(), chunk.getX(), chunk.getZ())) return;
        // The unload callback may follow the final chunk save snapshot. Never
        // restore a block or edit its saved journal here. Retire live leases and
        // request exact-generation recovery when the chunk is loaded again.
        RemovePoweredState.unloadChunk(chunk);
        TemporaryPower.retireChunk(chunk);
        PersistentDataContainer container = chunk.getPersistentDataContainer();
        for (NamespacedKey key : new HashSet<>(container.getKeys())) {
            if (!ourBlockKey(key)) continue;
            SavedBlock saved = read(chunk, key);
            if (saved == null) continue;
            PersistentDataContainer tag = value(container, key, PersistentDataType.TAG_CONTAINER);
            Integer x = value(tag, xKey, PersistentDataType.INTEGER);
            Integer y = value(tag, yKey, PersistentDataType.INTEGER);
            Integer z = value(tag, zKey, PersistentDataType.INTEGER);
            if (x != null && y != null && z != null && (x >> 4) == chunk.getX()
                && (z >> 4) == chunk.getZ() && key.equals(blockKey(x, y, z))) {
                requested.add(new RestoreRequest(new BlockKey(chunk.getWorld().getUID(), x, y, z), saved.generation));
            }
        }
        ScheduledTask watcher = watchers.remove(ChunkKey.of(chunk));
        if (watcher != null) watcher.cancel();
    }

    // Accepted edits replace the identity of a block, even if the new
    // BlockData is byte-for-byte identical to the old temporary state.
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) { invalidate(event.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        invalidate(event.getBlockPlaced());
        if (event instanceof BlockMultiPlaceEvent multi) {
            multi.getReplacedBlockStates().forEach(state -> invalidate(state.getBlock()));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplosion(BlockExplodeEvent event) { event.blockList().forEach(this::invalidate); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplosion(EntityExplodeEvent event) { event.blockList().forEach(this::invalidate); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonExtend(BlockPistonExtendEvent event) {
        event.getBlocks().forEach(block -> {
            invalidate(block);
            invalidate(block.getRelative(event.getDirection()));
        });
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPistonRetract(BlockPistonRetractEvent event) {
        event.getBlocks().forEach(block -> {
            invalidate(block);
            // Bukkit already reports the moved blocks' direction on retraction.
            invalidate(block.getRelative(event.getDirection()));
        });
    }

    private void invalidate(Block block) {
        Location point = block.getLocation();
        if (!plugin.isEnabled() || instance != this || !OwnedBlocks.accessible(point)) return;
        Chunk chunk = block.getChunk();
        NamespacedKey key = blockKey(point);
        if (!chunk.getPersistentDataContainer().has(key)) return;
        SavedBlock saved = read(chunk, key);
        // An invalid/unknown record is retained for inspection, not erased.
        if (saved == null) return;
        chunk.getPersistentDataContainer().remove(key);
        requested.remove(new RestoreRequest(BlockKey.of(point), saved.generation));
        TemporaryPower.recovered(point, saved.generation);
    }

    @EventHandler
    public void onEntitiesLoad(EntitiesLoadEvent event) {
        if (!plugin.isEnabled() || instance != this) return;
        for (Entity entity : event.getEntities()) {
            if (entity instanceof Wolf wolf) {
                // Entity insertion may still be finishing during the load event.
                wolf.getScheduler().execute(plugin, () -> inspectWolf(wolf), null, 1);
            }
        }
    }

    private void visit(Chunk chunk) {
        if (!plugin.isEnabled() || instance != this) return;
        World world = chunk.getWorld();
        int x = chunk.getX(), z = chunk.getZ();
        Runnable action = () -> {
            if (!plugin.isEnabled() || instance != this || !Bukkit.isOwnedByCurrentRegion(world, x, z)
                || !world.isChunkLoaded(x, z)) return;
            Chunk owned = world.getChunkAt(x, z);
            scan(owned, false);
            if (hasRecords(owned)) watch(owned);
            if (owned.isEntitiesLoaded()) {
                for (Entity entity : owned.getEntities()) {
                    if (entity instanceof Wolf wolf && Bukkit.isOwnedByCurrentRegion(wolf)) inspectWolf(wolf);
                }
            }
        };
        if (Bukkit.isOwnedByCurrentRegion(world, x, z)) action.run();
        else Bukkit.getRegionScheduler().execute(plugin, world, x, z, action);
    }

    private void watch(Chunk chunk) {
        ChunkKey key = ChunkKey.of(chunk);
        watchers.computeIfAbsent(key, ignored -> Bukkit.getRegionScheduler().runAtFixedRate(plugin,
            chunk.getWorld(), chunk.getX(), chunk.getZ(), task -> {
                World world = chunk.getWorld();
                if (!plugin.isEnabled() || instance != this || !world.isChunkLoaded(chunk.getX(), chunk.getZ())) {
                    task.cancel();
                    watchers.remove(key, task);
                    return;
                }
                if (!Bukkit.isOwnedByCurrentRegion(world, chunk.getX(), chunk.getZ())) {
                    throw new IllegalStateException("Temporary recovery outside chunk owner");
                }
                scan(chunk, false);
                if (!hasRecords(chunk)) {
                    task.cancel();
                    watchers.remove(key, task);
                }
            }, 20, 20));
    }

    private boolean hasRecords(Chunk chunk) {
        return chunk.getPersistentDataContainer().getKeys().stream().anyMatch(this::ourBlockKey);
    }

    private void scan(Chunk chunk, boolean force) {
        Set<NamespacedKey> keys = new HashSet<>(chunk.getPersistentDataContainer().getKeys());
        for (NamespacedKey key : keys) if (ourBlockKey(key)) restore(chunk, key, force, null);
        requested.removeIf(request -> request.block.world.equals(chunk.getWorld().getUID())
            && (request.block.x >> 4) == chunk.getX() && (request.block.z >> 4) == chunk.getZ()
            && !chunk.getPersistentDataContainer().has(blockKey(request.block.x, request.block.y, request.block.z)));
    }

    private void restore(Chunk chunk, NamespacedKey key, boolean force, String generation) {
        if (!Bukkit.isOwnedByCurrentRegion(chunk.getWorld(), chunk.getX(), chunk.getZ())) {
            throw new IllegalStateException("Temporary restoration outside chunk owner");
        }
        SavedBlock saved = read(chunk, key);
        if (saved == null) return;
        PersistentDataContainer data = chunk.getPersistentDataContainer().get(key, PersistentDataType.TAG_CONTAINER);
        Integer x = value(data, xKey, PersistentDataType.INTEGER);
        Integer y = value(data, yKey, PersistentDataType.INTEGER);
        Integer z = value(data, zKey, PersistentDataType.INTEGER);
        World world = chunk.getWorld();
        if (x == null || y == null || z == null || (x >> 4) != chunk.getX() || (z >> 4) != chunk.getZ()
            || y < world.getMinHeight() || y >= world.getMaxHeight() || !key.equals(blockKey(x, y, z))) {
            warn(key.toString(), "Invalid temporary block coordinates; journal retained");
            return;
        }
        BlockKey locationKey = new BlockKey(world.getUID(), x, y, z);
        RestoreRequest request = new RestoreRequest(locationKey, saved.generation);
        boolean requestedRestore = requested.contains(request);
        Block block = world.getBlockAt(x, y, z);
        Decision decision = decide(saved, block.getBlockData().getAsString(), session,
            System.currentTimeMillis(), force || requestedRestore, generation);
        if (decision == Decision.RETAIN) return;
        if (decision == Decision.RESTORE) {
            try {
                BlockData original = Bukkit.createBlockData(saved.original);
                block.setBlockData(original);
            } catch (IllegalArgumentException failure) {
                warn(key.toString(), "Unreadable original temporary block state; journal retained");
                return;
            }
        }
        // Block physics may synchronously invoke other plugin code: never erase a newer generation.
        SavedBlock current = read(chunk, key);
        if (current != null && current.generation.equals(saved.generation)) chunk.getPersistentDataContainer().remove(key);
        requested.remove(request);
        TemporaryPower.recovered(block.getLocation(), saved.generation);
    }

    private void write(Chunk chunk, NamespacedKey key, Location point, SavedBlock saved) {
        PersistentDataContainer tag = chunk.getPersistentDataContainer().getAdapterContext().newPersistentDataContainer();
        tag.set(xKey, PersistentDataType.INTEGER, point.getBlockX());
        tag.set(yKey, PersistentDataType.INTEGER, point.getBlockY());
        tag.set(zKey, PersistentDataType.INTEGER, point.getBlockZ());
        tag.set(originalKey, PersistentDataType.STRING, saved.original);
        tag.set(appliedKey, PersistentDataType.STRING, saved.applied);
        tag.set(generationKey, PersistentDataType.STRING, saved.generation);
        tag.set(sessionKey, PersistentDataType.STRING, saved.session);
        tag.set(expiresKey, PersistentDataType.LONG, saved.expires);
        chunk.getPersistentDataContainer().set(key, PersistentDataType.TAG_CONTAINER, tag);
    }

    private SavedBlock read(Chunk chunk, NamespacedKey key) {
        PersistentDataContainer tag = value(chunk.getPersistentDataContainer(), key, PersistentDataType.TAG_CONTAINER);
        if (tag == null) {
            if (chunk.getPersistentDataContainer().has(key)) warn(key.toString(), "Invalid temporary block journal type; retained");
            return null;
        }
        String original = value(tag, originalKey, PersistentDataType.STRING);
        String applied = value(tag, appliedKey, PersistentDataType.STRING);
        String generation = value(tag, generationKey, PersistentDataType.STRING);
        String oldSession = value(tag, sessionKey, PersistentDataType.STRING);
        Long expires = value(tag, expiresKey, PersistentDataType.LONG);
        if (original == null || original.isEmpty() || applied == null || applied.isEmpty()
            || !uuid(generation) || !uuid(oldSession) || expires == null || expires <= 0) {
            warn(key.toString(), "Invalid temporary block journal; retained without changing the world");
            return null;
        }
        try {
            if (!allowedTransition(Bukkit.createBlockData(original), Bukkit.createBlockData(applied))) {
                warn(key.toString(), "Invalid temporary block transition; journal retained");
                return null;
            }
        } catch (IllegalArgumentException failure) {
            warn(key.toString(), "Unreadable temporary block transition; journal retained");
            return null;
        }
        return new SavedBlock(original, applied, generation, oldSession, expires);
    }

    private static boolean allowedTransition(BlockData original, BlockData applied) {
        if (original instanceof Levelled lava && original.getMaterial() == Material.LAVA
            && lava.getLevel() == 0 && applied.equals(Material.MAGMA_BLOCK.createBlockData())) return true;
        BlockData powered = TemporaryPower.powered(original);
        return powered != null && powered.equals(applied);
    }

    private void inspectWolf(Wolf wolf) {
        if (!plugin.isEnabled() || instance != this || !Bukkit.isOwnedByCurrentRegion(wolf) || !wolf.isValid()) return;
        PersistentDataContainer tag = value(wolf.getPersistentDataContainer(), wolfKey, PersistentDataType.TAG_CONTAINER);
        if (tag == null) {
            if (wolf.getPersistentDataContainer().has(wolfKey)) warn(wolf.getUniqueId().toString(), "Invalid temporary wolf journal type; entity retained");
            return;
        }
        String generation = value(tag, generationKey, PersistentDataType.STRING);
        String oldSession = value(tag, sessionKey, PersistentDataType.STRING);
        String entity = value(tag, entityKey, PersistentDataType.STRING);
        Long expires = value(tag, expiresKey, PersistentDataType.LONG);
        if (!uuid(generation) || !uuid(oldSession) || !wolf.getUniqueId().toString().equals(entity)
            || expires == null || expires <= 0) {
            warn(wolf.getUniqueId().toString(), "Invalid temporary wolf journal; entity retained");
            return;
        }
        UUID id = wolf.getUniqueId();
        WolfWatch previous = wolves.remove(id);
        if (previous != null) previous.cancel();
        if (!session.equals(oldSession) || expires <= System.currentTimeMillis()) {
            wolf.remove();
            return;
        }
        long remaining = Math.max(1, expires - System.currentTimeMillis());
        long delay = Math.max(1, remaining / 50 + (remaining % 50 == 0 ? 0 : 1));
        WolfWatch watch = new WolfWatch();
        wolves.put(id, watch);
        try {
            watch.task = wolf.getScheduler().runDelayed(plugin, scheduled -> {
                if (wolves.remove(id, watch)) inspectWolf(wolf);
            }, () -> wolves.remove(id, watch), delay);
            if (watch.task == null || instance != this) {
                wolves.remove(id, watch);
                watch.cancel();
            }
        } catch (RuntimeException failure) {
            wolves.remove(id, watch);
            if (plugin.isEnabled() && instance == this) throw failure;
        }
    }

    private NamespacedKey blockKey(Location point) { return blockKey(point.getBlockX(), point.getBlockY(), point.getBlockZ()); }

    private NamespacedKey blockKey(int x, int y, int z) {
        return new NamespacedKey(plugin, BLOCK_PREFIX + (x & 15) + "_" + y + "_" + (z & 15));
    }

    private boolean ourBlockKey(NamespacedKey key) {
        return key.getNamespace().equals(originalKey.getNamespace()) && key.getKey().startsWith(BLOCK_PREFIX);
    }

    private static <P, C> C value(PersistentDataContainer container, NamespacedKey key, PersistentDataType<P, C> type) {
        return container.has(key, type) ? container.get(key, type) : null;
    }

    private void warn(String id, String message) {
        if (reported.add(id)) plugin.getLogger().warning(message + ": " + id);
    }

    private static boolean uuid(String value) {
        try { return value != null && UUID.fromString(value).toString().equals(value); }
        catch (IllegalArgumentException invalid) { return false; }
    }

    private static TemporaryRecovery current() {
        TemporaryRecovery recovery = instance;
        if (recovery == null || !recovery.plugin.isEnabled()) throw new IllegalStateException("Temporary recovery unavailable");
        return recovery;
    }

    enum Decision { RESTORE, DISCARD, RETAIN }
    record SavedBlock(String original, String applied, String generation, String session, long expires) {}

    static Decision decide(SavedBlock saved, String current, String session, long now, boolean force, String generation) {
        if (generation != null && !generation.equals(saved.generation)) return Decision.RETAIN;
        if (!current.equals(saved.applied)) return Decision.DISCARD;
        return force || !session.equals(saved.session) || now >= saved.expires ? Decision.RESTORE : Decision.RETAIN;
    }

    private record ChunkKey(UUID world, int x, int z) {
        static ChunkKey of(Chunk chunk) { return new ChunkKey(chunk.getWorld().getUID(), chunk.getX(), chunk.getZ()); }
    }

    private record BlockKey(UUID world, int x, int y, int z) {
        static BlockKey of(Location point) { return new BlockKey(point.getWorld().getUID(), point.getBlockX(), point.getBlockY(), point.getBlockZ()); }
    }

    private record RestoreRequest(BlockKey block, String generation) {}

    private static final class WolfWatch {
        private volatile ScheduledTask task;
        void cancel() {
            ScheduledTask current = task;
            if (current != null) current.cancel();
        }
    }
}
