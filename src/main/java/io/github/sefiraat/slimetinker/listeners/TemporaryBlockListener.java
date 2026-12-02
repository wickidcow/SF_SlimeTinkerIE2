package io.github.sefiraat.slimetinker.listeners;

import io.github.sefiraat.slimetinker.SlimeTinker;
import io.github.sefiraat.slimetinker.utils.TemporaryBlocks;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.world.ChunkLoadEvent;
import org.bukkit.event.world.ChunkUnloadEvent;

/** Recovery is local to the saved chunk; player edits retire the old receipt. */
public final class TemporaryBlockListener implements Listener {
    @EventHandler(priority = EventPriority.MONITOR)
    public void onLoad(ChunkLoadEvent event) {
        var chunk = event.getChunk();
        var world = chunk.getWorld();
        int x = chunk.getX(), z = chunk.getZ();
        Location point = new Location(world, x << 4, 0, z << 4);
        if (Bukkit.isOwnedByCurrentRegion(point)) TemporaryBlocks.recoverChunk(chunk, false);
        else Bukkit.getRegionScheduler().execute(SlimeTinker.getInstance(), point, () -> {
            if (Bukkit.isOwnedByCurrentRegion(point) && world.isChunkLoaded(x, z)) {
                TemporaryBlocks.recoverChunk(world.getChunkAt(x, z), false);
            }
        });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onUnload(ChunkUnloadEvent event) {
        var chunk = event.getChunk();
        Location point = new Location(chunk.getWorld(), chunk.getX() << 4, 0, chunk.getZ() << 4);
        if (Bukkit.isOwnedByCurrentRegion(point)) TemporaryBlocks.recoverChunk(chunk, true);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) { TemporaryBlocks.invalidate(event.getBlock()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) { TemporaryBlocks.invalidate(event.getBlockPlaced()); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplosion(BlockExplodeEvent event) {
        event.blockList().forEach(TemporaryBlocks::invalidate);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEntityExplosion(EntityExplodeEvent event) {
        event.blockList().forEach(TemporaryBlocks::invalidate);
    }
}
