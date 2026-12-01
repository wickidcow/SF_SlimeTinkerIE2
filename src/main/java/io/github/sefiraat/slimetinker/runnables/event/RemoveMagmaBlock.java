package io.github.sefiraat.slimetinker.runnables.event;

import io.github.sefiraat.slimetinker.SlimeTinker;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.block.Block;

public class RemoveMagmaBlock implements Runnable {

    private final Block block;

    public RemoveMagmaBlock(Block block) {
        this.block = block;
    }

    public void schedule(long delay) {
        Bukkit.getRegionScheduler().runDelayed(SlimeTinker.getInstance(), block.getLocation(), task -> run(), delay);
    }

    @Override
    public void run() {
        if (!Bukkit.isOwnedByCurrentRegion(block.getLocation())) {
            throw new IllegalStateException("Magma restoration outside owning region");
        }
        // Do not replace a different block placed or broken during the delay.
        if (block.getType() == Material.MAGMA_BLOCK) {
            block.setType(Material.LAVA);
        }
    }
}
