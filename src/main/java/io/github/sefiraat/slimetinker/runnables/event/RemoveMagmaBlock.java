package io.github.sefiraat.slimetinker.runnables.event;

import io.github.sefiraat.slimetinker.SlimeTinker;
import io.github.sefiraat.slimetinker.utils.OwnedBlocks;
import io.github.sefiraat.slimetinker.utils.TemporaryBlocks;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.Levelled;

/** A temporary lava bridge shares the chunk-local restart recovery contract. */
public final class RemoveMagmaBlock implements Runnable {
    private final TemporaryBlocks.Lease lease;

    private RemoveMagmaBlock(TemporaryBlocks.Lease lease) { this.lease = lease; }

    /** Only source lava may be temporarily solidified; preserve its exact BlockData. */
    public static boolean solidify(Block block, long delay) {
        if (!OwnedBlocks.accessible(block.getLocation()) || block.getType() != Material.LAVA
            || !(block.getBlockData() instanceof Levelled lava) || lava.getLevel() != 0) return false;
        TemporaryBlocks.Lease lease = TemporaryBlocks.apply(block, Material.MAGMA_BLOCK.createBlockData());
        if (lease == null) return false;
        RemoveMagmaBlock task = new RemoveMagmaBlock(lease);
        try {
            Bukkit.getRegionScheduler().runDelayed(SlimeTinker.getInstance(), lease.location(), scheduled -> task.run(), delay);
        } catch (RuntimeException | Error failure) {
            TemporaryBlocks.release(lease);
            throw failure;
        }
        return true;
    }

    @Override
    public void run() { TemporaryBlocks.release(lease); }
}
