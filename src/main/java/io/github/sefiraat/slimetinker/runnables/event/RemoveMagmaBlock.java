package io.github.sefiraat.slimetinker.runnables.event;

import io.github.sefiraat.slimetinker.SlimeTinker;
import io.github.sefiraat.slimetinker.utils.OwnedBlocks;
import io.github.sefiraat.slimetinker.utils.TemporaryRecovery;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;

public class RemoveMagmaBlock implements Runnable {

    private final Location location;
    private TemporaryRecovery.Handle recovery;

    public RemoveMagmaBlock(Block block) {
        this.location = block.getLocation();
    }

    public void schedule(long delay) {
        if (delay <= 0) throw new IllegalArgumentException("Magma lifetime must be positive");
        SlimeTinker plugin = SlimeTinker.getInstance();
        if (plugin == null || !plugin.isEnabled() || !OwnedBlocks.accessible(location)) return;
        TemporaryRecovery.recoverAt(location);
        BlockData original = location.getBlock().getBlockData();
        if (original.getMaterial() != Material.LAVA) return;
        // Capture the complete lava state before replacing it; no inferred source level on recovery.
        recovery = TemporaryRecovery.apply(location, original, Material.MAGMA_BLOCK.createBlockData(),
            Math.multiplyExact(delay, 50L));
        if (recovery != null) Bukkit.getRegionScheduler().runDelayed(plugin, location, task -> run(), delay);
    }

    @Override
    public void run() {
        TemporaryRecovery.restore(recovery);
    }
}
