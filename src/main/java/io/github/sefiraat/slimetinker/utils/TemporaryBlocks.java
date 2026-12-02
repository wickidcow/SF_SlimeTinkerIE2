package io.github.sefiraat.slimetinker.utils;

import io.github.sefiraat.slimetinker.SlimeTinker;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.block.Block;
import org.bukkit.block.data.AnaloguePowerable;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.Levelled;
import org.bukkit.block.data.Lightable;
import org.bukkit.block.data.Powerable;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import java.util.regex.Pattern;

/**
 * Chunk-owned recovery receipts for temporary trait block changes. The receipt and
 * block are saved in the same chunk, not an unrelated player/world data file.
 * Restore only an exact forced state and never load a chunk merely to restore it.
 */
public final class TemporaryBlocks {
    private static final String PREFIX = "temporary_block_v1/";
    private static final Pattern COORDINATES = Pattern.compile("([0-9]{1,2})/(-?[0-9]{1,5})/([0-9]{1,2})");
    private record BlockKey(UUID world, int x, int y, int z) {
        static BlockKey of(Block block) {
            return new BlockKey(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ());
        }
    }
    private static final ConcurrentMap<BlockKey, Lease> ACTIVE = new ConcurrentHashMap<>();

    private TemporaryBlocks() {}

    public static final class Lease {
        private final Location point;
        private final String receipt;
        private final BlockKey key;
        private Lease(Location point, String receipt, BlockKey key) {
            this.point = point;
            this.receipt = receipt;
            this.key = key;
        }
        public Location location() { return point.clone(); }
    }

    private static NamespacedKey key(Block block) {
        return new NamespacedKey(SlimeTinker.getInstance(), PREFIX + (block.getX() & 15)
            + "/" + block.getY() + "/" + (block.getZ() & 15));
    }

    static BlockData powered(BlockData original) {
        BlockData forced = original.clone();
        if (forced instanceof Powerable power) power.setPowered(true);
        else if (forced instanceof AnaloguePowerable power) power.setPower(15);
        else if (forced instanceof Lightable light) light.setLit(true);
        else return null;
        return original.equals(forced) ? null : forced;
    }

    private static boolean allowedTransition(BlockData original, BlockData forced) {
        if (original instanceof Levelled lava && original.getMaterial() == Material.LAVA
            && lava.getLevel() == 0 && forced.getMaterial() == Material.MAGMA_BLOCK) {
            return forced.equals(Material.MAGMA_BLOCK.createBlockData());
        }
        BlockData expected = powered(original);
        return expected != null && expected.equals(forced);
    }

    /** Record an exact original/forced pair before the owning region changes the block. */
    public static Lease apply(Block block, BlockData forced) {
        Location point = block.getLocation();
        if (!OwnedBlocks.accessible(point)) return null;
        BlockData original = block.getBlockData();
        if (!allowedTransition(original, forced)) return null;
        PersistentDataContainer data = block.getChunk().getPersistentDataContainer();
        NamespacedKey key = key(block);
        if (data.has(key)) return null; // Never overwrite a live or unresolved receipt.
        String receipt = UUID.randomUUID() + "\n" + original.getAsString() + "\n" + forced.getAsString();
        Lease lease = new Lease(point, receipt, BlockKey.of(block));
        data.set(key, PersistentDataType.STRING, receipt);
        ACTIVE.put(lease.key, lease);
        try {
            block.setBlockData(forced);
            return lease;
        } catch (RuntimeException | Error failure) {
            ACTIVE.remove(lease.key, lease);
            // Retain the receipt if the setter partially applied the change.
            throw failure;
        }
    }

    static boolean current(Lease lease) {
        if (!OwnedBlocks.accessible(lease.point)) return false;
        Block block = lease.point.getBlock();
        return ACTIVE.get(lease.key) == lease && lease.receipt.equals(
            block.getChunk().getPersistentDataContainer().get(key(block), PersistentDataType.STRING));
    }

    /** Restore the current receipt, never a newer lease at the same location. */
    public static void release(Lease lease) {
        Location point = lease.point;
        if (!Bukkit.isOwnedByCurrentRegion(point)) throw new IllegalStateException("Temporary block outside owner");
        ACTIVE.remove(lease.key, lease);
        if (!OwnedBlocks.accessible(point)) return; // Chunk load will recover the retained receipt.
        Block block = point.getBlock();
        PersistentDataContainer data = block.getChunk().getPersistentDataContainer();
        NamespacedKey key = key(block);
        if (lease.receipt.equals(data.get(key, PersistentDataType.STRING))) {
            restore(block, data, key, lease.receipt, true);
        }
    }

    /** Forget a receipt when an accepted break/place/explosion supersedes the block. */
    public static void invalidate(Block block) {
        Location point = block.getLocation();
        if (!OwnedBlocks.accessible(point)) return;
        PersistentDataContainer data = block.getChunk().getPersistentDataContainer();
        NamespacedKey key = key(block);
        if (data.has(key)) {
            ACTIVE.remove(BlockKey.of(block));
            data.remove(key);
        }
    }

    /**
     * Unload may occur after a chunk's final save snapshot. Never mutate its
     * blocks or PDC there: retire in-memory tokens and let the saved receipt
     * be recovered when the chunk next loads. No Bukkit world reads are needed.
     */
    public static void retireChunk(UUID world, int chunkX, int chunkZ) {
        ACTIVE.forEach((key, lease) -> {
            if (key.world.equals(world) && (key.x >> 4) == chunkX && (key.z >> 4) == chunkZ) {
                ACTIVE.remove(key, lease);
            }
        });
    }

    /** Called on the chunk owner after load. Invalid receipts remain for inspection. */
    public static void recoverChunk(Chunk chunk) {
        Location owner = new Location(chunk.getWorld(), chunk.getX() << 4, 0, chunk.getZ() << 4);
        if (!Bukkit.isOwnedByCurrentRegion(owner)) throw new IllegalStateException("Chunk recovery outside owner");
        PersistentDataContainer data = chunk.getPersistentDataContainer();
        String namespace = new NamespacedKey(SlimeTinker.getInstance(), "temporary_block_v1").getNamespace();
        for (NamespacedKey key : data.getKeys()) {
            if (!key.getNamespace().equals(namespace) || !key.getKey().startsWith(PREFIX)) continue;
            var match = COORDINATES.matcher(key.getKey().substring(PREFIX.length()));
            if (!match.matches()) continue;
            int x = Integer.parseInt(match.group(1));
            int y = Integer.parseInt(match.group(2));
            int z = Integer.parseInt(match.group(3));
            if (x > 15 || z > 15 || y < chunk.getWorld().getMinHeight() || y >= chunk.getWorld().getMaxHeight()) continue;
            Block block = chunk.getBlock(x, y, z);
            String receipt = data.get(key, PersistentDataType.STRING);
            Lease active = ACTIVE.get(BlockKey.of(block));
            if (active != null && active.receipt.equals(receipt)) continue;
            if (receipt == null) continue;
            restore(block, data, key, receipt, false);
        }
    }

    private static void restore(Block block, PersistentDataContainer data, NamespacedKey key, String receipt,
                                boolean physics) {
        String[] fields = receipt.split("\n", -1);
        BlockData original;
        BlockData forced;
        try {
            if (fields.length != 3) throw new IllegalArgumentException("Invalid field count");
            UUID.fromString(fields[0]);
            original = Bukkit.createBlockData(fields[1]);
            forced = Bukkit.createBlockData(fields[2]);
            if (!allowedTransition(original, forced)) throw new IllegalArgumentException("Invalid temporary transition");
        } catch (IllegalArgumentException failure) {
            SlimeTinker.getInstance().getLogger().warning("Retained invalid temporary block receipt " + key);
            return;
        }
        // Never write a replacement state, or replay a receipt over a later lease.
        if (forced.equals(block.getBlockData())) block.setBlockData(original, physics);
        data.remove(key);
    }
}
