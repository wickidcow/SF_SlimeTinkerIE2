package io.github.wickidcow.validation;

import io.github.sefiraat.slimetinker.runnables.event.RemoveMagmaBlock;
import io.github.sefiraat.slimetinker.utils.TemporaryPower;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.type.Switch;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/** Real unload/load callbacks verify deferred recovery in a separate disposable chunk. */
public final class TemporaryUnloadProbe implements Listener {
    private enum Phase { PREPARING, WAITING_UNLOAD, RELOADING, VERIFYING, COMPLETE }

    private final JavaPlugin probe;
    private final World world;
    private final Location point;
    private final int chunkX;
    private final int chunkZ;
    private final int index;
    private final boolean restart;
    private final CompletableFuture<Void> done = new CompletableFuture<>();
    private final AtomicBoolean unloadObserved = new AtomicBoolean();
    private final AtomicBoolean reloadObserved = new AtomicBoolean();
    private volatile Phase phase = Phase.PREPARING;
    private volatile ScheduledTask timeout;
    private volatile Boolean unloadRequestResult;
    private Map<String, byte[]> unloadJournals;
    private List<String> unloadBlocks;
    private BlockData originalPower;
    private BlockData originalLava;
    private TemporaryPower.Lease powerLease;
    private TemporaryPower.Lease replacedLease;

    private TemporaryUnloadProbe(JavaPlugin probe, Location home, int index, boolean restart) {
        this.probe = probe;
        this.world = home.getWorld();
        this.chunkX = (home.getBlockX() >> 4) + 32;
        this.chunkZ = (home.getBlockZ() >> 4) + 32;
        this.point = new Location(world, (chunkX << 4) + 4, 100, (chunkZ << 4) + 4);
        this.index = index;
        this.restart = restart;
    }

    /** Keeps the fixture 512 blocks from the player home and uses only its own chunk ticket. */
    public static CompletableFuture<Void> exercise(JavaPlugin probe, Location home, int index, boolean restart) {
        TemporaryUnloadProbe fixture = new TemporaryUnloadProbe(probe, home, index, restart);
        try {
            Bukkit.getPluginManager().registerEvents(fixture, probe);
            fixture.timeout = Bukkit.getGlobalRegionScheduler().runDelayed(probe,
                task -> fixture.fail(new IllegalStateException("native chunk recovery timed out: " + fixture.phase
                    + "; unloadChunk result=" + fixture.unloadRequestResult)), 800);
            fixture.world.getChunkAtAsync(fixture.chunkX, fixture.chunkZ, true).whenComplete((ignored, failure) -> {
                if (failure != null) fixture.fail(failure);
                else fixture.owned(() -> fixture.prepare(fixture.loadedChunk()));
            });
        } catch (Throwable failure) { fixture.fail(failure); }
        return fixture.done;
    }

    private void prepare(Chunk chunk) throws Exception {
        chunk.addPluginChunkTicket(probe);
        Switch lever = (Switch) Material.LEVER.createBlockData();
        lever.setAttachedFace(FaceAttachable.AttachedFace.FLOOR);
        lever.setFacing(BlockFace.EAST);
        lever.setPowered(false);
        originalPower = lever.clone();
        Block power = point.getBlock();
        power.getRelative(BlockFace.DOWN).setType(Material.STONE, false);
        power.setBlockData(originalPower, false);
        powerLease = TemporaryPower.acquire(power.getLocation());
        require(powerLease != null, "unload power lease missing");

        Block magma = point.clone().add(3, 0, 0).getBlock();
        for (BlockFace face : new BlockFace[] {BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
            magma.getRelative(face).setType(Material.STONE, false);
        }
        originalLava = Material.LAVA.createBlockData();
        magma.setBlockData(originalLava, false);
        new RemoveMagmaBlock(magma).schedule(6_000);
        require(magma.getType() == Material.MAGMA_BLOCK, "unload magma journal missing");

        Block replaced = point.clone().add(6, 0, 0).getBlock();
        replaced.getRelative(BlockFace.DOWN).setType(Material.STONE, false);
        replaced.setBlockData(originalPower, false);
        replacedLease = TemporaryPower.acquire(replaced.getLocation());
        require(replacedLease != null, "unload replacement lease missing");
        replaced.setType(Material.GOLD_BLOCK, false);
        require(journals(chunk).size() == 3, "unload fixture must have three genuine journals");

        phase = Phase.WAITING_UNLOAD;
        chunk.removePluginChunkTicket(probe);
        // This requests a genuine server unload, not a synthetic event. Other
        // engine tickets may delay completion; the actual callbacks are required.
        if (Bukkit.isOwnedByCurrentRegion(world, chunkX, chunkZ)) {
            unloadRequestResult = world.unloadChunk(chunkX, chunkZ, true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void beforeUnload(ChunkUnloadEvent event) {
        if (!matches(event.getChunk()) || phase != Phase.WAITING_UNLOAD || done.isDone()) return;
        try {
            requireOwner();
            require(((Switch) point.getBlock().getBlockData()).isPowered(), "power expired before real unload");
            require(point.clone().add(3, 0, 0).getBlock().getType() == Material.MAGMA_BLOCK, "magma expired before real unload");
            unloadJournals = journals(event.getChunk());
            require(unloadJournals.size() == 3, "journals disappeared before real unload");
            unloadBlocks = blockStates();
        } catch (Throwable failure) { fail(failure); }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void afterUnload(ChunkUnloadEvent event) {
        if (!matches(event.getChunk()) || phase != Phase.WAITING_UNLOAD || done.isDone()) return;
        try {
            requireOwner();
            require(unloadJournals != null && unloadBlocks != null, "real unload did not reach both priorities");
            Map<String, byte[]> after = journals(event.getChunk());
            require(unloadJournals.keySet().equals(after.keySet()), "unload callback changed saved journal keys");
            for (String key : unloadJournals.keySet()) {
                require(Arrays.equals(unloadJournals.get(key), after.get(key)), "unload callback changed saved journal data");
            }
            require(unloadBlocks.equals(blockStates()), "unload callback changed the final block snapshot");
            require(unloadObserved.compareAndSet(false, true), "duplicate fixture unload");
            phase = Phase.RELOADING;
            Bukkit.getGlobalRegionScheduler().runDelayed(probe, task -> awaitUnloaded(0), 2);
        } catch (Throwable failure) { fail(failure); }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void afterLoad(ChunkLoadEvent event) {
        if (!matches(event.getChunk()) || (phase != Phase.RELOADING && phase != Phase.VERIFYING)
            || !unloadObserved.get() || done.isDone()) return;
        try {
            requireOwner();
            require(reloadObserved.compareAndSet(false, true), "duplicate fixture reload");
        } catch (Throwable failure) { fail(failure); }
    }

    private void awaitUnloaded(int attempt) {
        if (done.isDone()) return;
        try {
            // Pinned Folia 26.3-30 CraftWorld snapshots a concurrent loaded-chunk
            // map here. Inspect only immutable world/coordinates on this thread.
            boolean listed = Arrays.stream(world.getLoadedChunks()).anyMatch(this::matches);
            if (listed) {
                require(attempt < 200, "chunk remained loaded after unload callback; unloadChunk result=" + unloadRequestResult);
                Bukkit.getGlobalRegionScheduler().runDelayed(probe, task -> awaitUnloaded(attempt + 1), 1);
                return;
            }
            // Disappearance is only a prerequisite: the real load callback and
            // subsequent owner-local recovery assertions are still mandatory.
            reload();
        } catch (Throwable failure) { fail(failure); }
    }

    private void reload() {
        if (done.isDone()) return;
        try {
            world.getChunkAtAsync(chunkX, chunkZ, true).whenComplete((ignored, failure) -> {
                if (failure != null) fail(failure);
                else owned(() -> {
                    loadedChunk().addPluginChunkTicket(probe);
                    phase = Phase.VERIFYING;
                    verifyReload(0);
                });
            });
        } catch (Throwable failure) { fail(failure); }
    }

    private void verifyReload(int attempt) throws Exception {
        requireOwner();
        if (done.isDone()) return;
        // Unlike the global snapshot, this status getter is used only on the
        // owning region. Never let a verification read synchronously reload it.
        if (!world.isChunkLoaded(chunkX, chunkZ)) {
            retryVerification(attempt);
            return;
        }
        Chunk chunk = loadedChunk();
        boolean restored = originalPower.equals(point.getBlock().getBlockData())
            && originalLava.equals(point.clone().add(3, 0, 0).getBlock().getBlockData());
        if (done.isDone()) return;
        if (!reloadObserved.get() || !restored || !journals(chunk).isEmpty()) {
            retryVerification(attempt);
            return;
        }
        if (done.isDone()) return;
        require(point.clone().add(6, 0, 0).getBlock().getType() == Material.GOLD_BLOCK, "unload recovery overwrote replacement");
        TemporaryPower.Lease fresh = TemporaryPower.acquire(point);
        require(fresh != null, "reloaded block could not acquire a fresh generation");
        TemporaryPower.release(powerLease);
        require(((Switch) point.getBlock().getBlockData()).isPowered(), "old unloaded lease changed new generation");
        TemporaryPower.release(fresh);
        TemporaryPower.release(replacedLease);
        require(originalPower.equals(point.getBlock().getBlockData()), "fresh generation did not restore exact lever");
        require(point.clone().add(6, 0, 0).getBlock().getType() == Material.GOLD_BLOCK, "old replacement lease changed block");
        require(journals(chunk).isEmpty(), "fixture left temporary journals after recovery");
        succeed(chunk);
    }

    private void retryVerification(int attempt) {
        require(attempt < 40, "real reload did not automatically restore exact states and retire journals");
        Bukkit.getRegionScheduler().runDelayed(probe, point, task -> {
            try { if (!done.isDone()) verifyReload(attempt + 1); }
            catch (Throwable failure) { fail(failure); }
        }, 1);
    }

    private synchronized void succeed(Chunk chunk) {
        if (done.isDone()) return;
        phase = Phase.COMPLETE;
        timeout.cancel();
        HandlerList.unregisterAll(this);
        chunk.removePluginChunkTicket(probe);
        probe.getLogger().info("TINKER_FOLIA_TEMPORARY_UNLOAD_PASS index=" + index + " restart=" + restart
            + " real unload/load events; unchanged final snapshot; exact restoration; replacement and stale lease preserved");
        done.complete(null);
    }

    private Map<String, byte[]> journals(Chunk chunk) throws Exception {
        Map<String, byte[]> result = new HashMap<>();
        PersistentDataContainer data = chunk.getPersistentDataContainer();
        for (NamespacedKey key : data.getKeys()) {
            if (!key.getNamespace().equals("slimetinker") || !key.getKey().startsWith("temporary_block_v1_")) continue;
            PersistentDataContainer saved = data.get(key, PersistentDataType.TAG_CONTAINER);
            require(saved != null, "fixture journal type changed");
            result.put(key.toString(), saved.serializeToBytes());
        }
        return result;
    }

    private List<String> blockStates() {
        return List.of(point.getBlock().getBlockData().getAsString(),
            point.clone().add(3, 0, 0).getBlock().getBlockData().getAsString(),
            point.clone().add(6, 0, 0).getBlock().getBlockData().getAsString());
    }

    private boolean matches(Chunk chunk) {
        return chunk.getWorld().equals(world) && chunk.getX() == chunkX && chunk.getZ() == chunkZ;
    }

    private void requireOwner() {
        require(Bukkit.isOwnedByCurrentRegion(world, chunkX, chunkZ), "native unload fixture outside chunk owner");
    }

    private Chunk loadedChunk() {
        requireOwner();
        require(world.isChunkLoaded(chunkX, chunkZ), "async-loaded chunk retired before the fixture acquired its ticket");
        return world.getChunkAt(chunkX, chunkZ);
    }

    private void owned(Action action) {
        if (done.isDone()) return;
        try {
            // Acquire the fixture ticket before the async-load callback's
            // temporary ticket retires whenever completion already owns it.
            if (Bukkit.isOwnedByCurrentRegion(world, chunkX, chunkZ) && world.isChunkLoaded(chunkX, chunkZ)) {
                action.run();
            } else {
                Bukkit.getRegionScheduler().execute(probe, point, () -> {
                    if (done.isDone()) return;
                    try { requireOwner(); action.run(); }
                    catch (Throwable failure) { fail(failure); }
                });
            }
        } catch (Throwable failure) { fail(failure); }
    }

    private synchronized void fail(Throwable failure) {
        if (done.isDone()) return;
        ScheduledTask deadline = timeout;
        if (deadline != null) deadline.cancel();
        HandlerList.unregisterAll(this);
        done.completeExceptionally(failure);
    }

    @FunctionalInterface
    private interface Action { void run() throws Exception; }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
