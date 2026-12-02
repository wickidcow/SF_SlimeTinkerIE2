package io.github.wickidcow.validation;

import io.github.sefiraat.slimetinker.runnables.event.RemoveMagmaBlock;
import io.github.sefiraat.slimetinker.runnables.event.RemoveWolf;
import io.github.sefiraat.slimetinker.utils.TemporaryPower;
import io.github.sefiraat.slimetinker.utils.TemporaryRecovery;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.type.Switch;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Wolf;
import org.bukkit.event.block.BlockPistonExtendEvent;
import org.bukkit.event.block.BlockPistonRetractEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Properties;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Seeds genuine active effects for a clean two-JVM restart and checks exact, owner-local recovery. */
public final class TemporaryRecoveryProbe {
    private TemporaryRecoveryProbe() {}

    /** Use a base inside the already-ticketed chunk, e.g. the regional home minus four X and Z. */
    public static CompletableFuture<Void> exercise(JavaPlugin probe, Location base, int index, boolean restart) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        Bukkit.getRegionScheduler().execute(probe, base, () -> {
            try {
                require(Bukkit.isOwnedByCurrentRegion(base), "temporary fixture outside owner");
                require(base.getChunk().isEntitiesLoaded(), "temporary fixture entities not loaded");
                if (restart) verifyRestart(probe, base, index, 0, done);
                else seed(probe, base, index, done);
            } catch (Throwable failure) { done.completeExceptionally(failure); }
        });
        return done;
    }

    private static void seed(JavaPlugin probe, Location base, int index, CompletableFuture<Void> done) throws Exception {
        Block power = base.getBlock();
        power.getRelative(BlockFace.DOWN).setType(Material.STONE, false);
        Switch original = (Switch) Material.LEVER.createBlockData();
        original.setAttachedFace(FaceAttachable.AttachedFace.FLOOR);
        original.setFacing(BlockFace.EAST);
        original.setPowered(false);
        power.setBlockData(original, false);

        // A released old handle must not depower a new generation at the same coordinates.
        var stale = TemporaryPower.acquire(power.getLocation());
        require(stale != null, "stale generation setup failed");
        power.setBlockData(original, false);
        TemporaryRecovery.recoverAt(power.getLocation());
        var current = TemporaryPower.acquire(power.getLocation());
        require(current != null, "replacement generation setup failed");
        TemporaryPower.release(stale);
        require(((Switch) power.getBlockData()).isPowered(), "stale release changed a newer generation");
        TemporaryPower.release(current);
        require(original.equals(power.getBlockData()), "generation test did not restore original data");

        var first = TemporaryPower.acquire(power.getLocation());
        var remaining = TemporaryPower.acquire(power.getLocation());
        require(first != null && remaining != null, "persistent overlap acquisition failed");
        TemporaryPower.release(first);
        require(((Switch) power.getBlockData()).isPowered(), "overlap restored before the last lease");
        Bukkit.getRegionScheduler().runAtFixedRate(probe, power.getLocation(), task -> {
            if (!probe.isEnabled() || !TemporaryPower.renew(remaining)) task.cancel();
        }, 40, 40);

        Block magma = base.clone().add(2, 0, 0).getBlock();
        containLava(magma);
        BlockData originalLava = Material.LAVA.createBlockData();
        magma.setBlockData(originalLava, false);
        new RemoveMagmaBlock(magma).schedule(6_000);
        require(magma.getType() == Material.MAGMA_BLOCK, "persistent magma was not applied");

        Block replacement = base.clone().add(4, 0, 0).getBlock();
        replacement.getRelative(BlockFace.DOWN).setType(Material.STONE, false);
        replacement.setBlockData(original, false);
        require(TemporaryPower.acquire(replacement.getLocation()) != null, "replacement pulse not applied");
        replacement.setType(Material.GOLD_BLOCK, false);

        // Exercise the accepted-edit listener with an identical replacement.
        // Synthetic piston event: isolate listener behavior from vanilla physics.
        Block identical = base.clone().add(4, 0, 2).getBlock();
        containLava(identical);
        identical.setBlockData(originalLava, false);
        new RemoveMagmaBlock(identical).schedule(2);
        require(identical.getType() == Material.MAGMA_BLOCK, "identical replacement setup failed");
        Block piston = base.clone().add(4, 2, 2).getBlock();
        piston.setType(Material.PISTON, false);
        BlockPistonExtendEvent accepted = new BlockPistonExtendEvent(piston, java.util.List.of(identical), BlockFace.UP);
        Bukkit.getPluginManager().callEvent(accepted);
        require(!accepted.isCancelled(), "synthetic replacement event was cancelled");
        identical.setType(Material.AIR, false);
        identical.setType(Material.MAGMA_BLOCK, false);
        BlockData unrelated = Material.GOLD_BLOCK.createBlockData();
        require(TemporaryRecovery.apply(identical.getLocation(), identical.getBlockData(), unrelated, 1000) == null,
            "illegal transition was accepted");
        require(identical.getType() == Material.MAGMA_BLOCK, "illegal transition changed block");

        // The native event's direction is already the block movement direction,
        // including retraction. Exercise destination invalidation and preserve
        // the unrelated journal on the opposite side with a synthetic event.
        Block retractDestination = base.clone().add(5, 8, 6).getBlock();
        Block opposite = base.clone().add(7, 8, 6).getBlock();
        for (Block block : java.util.List.of(retractDestination, opposite)) {
            containLava(block);
            block.setBlockData(originalLava, false);
        }
        BlockData appliedMagma = Material.MAGMA_BLOCK.createBlockData();
        var destinationHandle = TemporaryRecovery.apply(retractDestination.getLocation(), originalLava, appliedMagma, 300_000);
        var oppositeHandle = TemporaryRecovery.apply(opposite.getLocation(), originalLava, appliedMagma, 300_000);
        require(destinationHandle != null && oppositeHandle != null, "retract journal setup failed");
        Block moved = base.clone().add(6, 8, 6).getBlock();
        moved.setType(Material.MAGMA_BLOCK, false);
        Block retractPiston = base.clone().add(4, 8, 6).getBlock();
        retractPiston.setType(Material.STICKY_PISTON, false);
        BlockPistonRetractEvent retract = new BlockPistonRetractEvent(retractPiston, java.util.List.of(moved), BlockFace.WEST);
        Bukkit.getPluginManager().callEvent(retract);
        require(!retract.isCancelled(), "synthetic retract event was cancelled");
        retractDestination.setType(Material.AIR, false);
        retractDestination.setType(Material.MAGMA_BLOCK, false);
        TemporaryRecovery.restore(destinationHandle);
        TemporaryRecovery.restore(oppositeHandle);
        require(retractDestination.getType() == Material.MAGMA_BLOCK, "stale retract handle overwrote identical replacement");
        require(originalLava.equals(opposite.getBlockData()), "retract invalidated the unrelated opposite journal");

        Wolf tagged = spawnWolf(base.clone().add(0, 3, 2));
        Wolf ordinary = spawnWolf(base.clone().add(1, 3, 2));
        new RemoveWolf(tagged).schedule(6_000);
        Wolf expiresNormally = spawnWolf(base.clone().add(2, 3, 2));
        new RemoveWolf(expiresNormally).schedule(2);

        Block quick = base.clone().add(2, 0, 3).getBlock();
        containLava(quick);
        quick.setBlockData(originalLava, false);
        new RemoveMagmaBlock(quick).schedule(2);
        require(quick.getType() == Material.MAGMA_BLOCK, "short-lived magma was not applied");

        Properties receipt = new Properties();
        receipt.setProperty("power", original.getAsString());
        receipt.setProperty("magma", originalLava.getAsString());
        receipt.setProperty("tagged-wolf", tagged.getUniqueId().toString());
        receipt.setProperty("ordinary-wolf", ordinary.getUniqueId().toString());
        Path receiptPath = receipt(probe, index);
        Files.createDirectories(receiptPath.getParent());
        try (var writer = Files.newBufferedWriter(receiptPath)) { receipt.store(writer, "Native temporary state originals"); }
        UUID quickWolf = expiresNormally.getUniqueId();
        Bukkit.getRegionScheduler().runDelayed(probe, base, task -> {
            try {
                require(originalLava.equals(quick.getBlockData()), "normal magma deadline lost exact original");
                require(Arrays.stream(base.getChunk().getEntities()).noneMatch(entity -> entity.getUniqueId().equals(quickWolf)),
                    "normal temporary wolf deadline was not honored");
                require(((Switch) power.getBlockData()).isPowered() && magma.getType() == Material.MAGMA_BLOCK,
                    "restart fixtures did not remain active");
                require(replacement.getType() == Material.GOLD_BLOCK, "replacement overwritten before restart");
                require(identical.getType() == Material.MAGMA_BLOCK, "old timer overwrote identical replacement");
                require(retractDestination.getType() == Material.MAGMA_BLOCK, "old retract journal replaced accepted destination");
                require(originalLava.equals(opposite.getBlockData()), "unrelated opposite destination changed");
                require(tagged.isValid() && ordinary.isValid(), "long-lived wolves missing before restart");
                probe.getLogger().info("TINKER_FOLIA_TEMPORARY_RECOVERY_PASS index=" + index
                    + " restart=false; stale generation; overlap; normal deadlines; active restart journals");
                done.complete(null);
            } catch (Throwable failure) { done.completeExceptionally(failure); }
        }, 20);
    }

    private static void verifyRestart(JavaPlugin probe, Location base, int index, int attempt,
                                      CompletableFuture<Void> done) {
        Bukkit.getRegionScheduler().runDelayed(probe, base, task -> {
            try {
                Properties saved = new Properties();
                try (var reader = Files.newBufferedReader(receipt(probe, index))) { saved.load(reader); }
                UUID tagged = UUID.fromString(saved.getProperty("tagged-wolf"));
                UUID ordinary = UUID.fromString(saved.getProperty("ordinary-wolf"));
                Entity[] entities = base.getChunk().getEntities();
                boolean restored = base.getBlock().getBlockData().getAsString().equals(saved.getProperty("power"))
                    && base.clone().add(2, 0, 0).getBlock().getBlockData().getAsString().equals(saved.getProperty("magma"));
                boolean taggedRemoved = Arrays.stream(entities).noneMatch(entity -> entity.getUniqueId().equals(tagged));
                if (!restored || !taggedRemoved) {
                    require(attempt < 20, "prior-session temporary journals did not recover: blocks=" + restored
                        + " taggedWolfRemoved=" + taggedRemoved);
                    verifyRestart(probe, base, index, attempt + 1, done);
                    return;
                }
                require(base.clone().add(4, 0, 0).getBlock().getType() == Material.GOLD_BLOCK,
                    "user replacement was overwritten during restart recovery");
                require(base.clone().add(4, 0, 2).getBlock().getType() == Material.MAGMA_BLOCK,
                    "restart overwrote identical replacement");
                require(base.clone().add(5, 8, 6).getBlock().getType() == Material.MAGMA_BLOCK,
                    "restart overwrote accepted retract destination");
                require(base.clone().add(7, 8, 6).getBlock().getBlockData().getAsString().equals(saved.getProperty("magma")),
                    "restart changed unrelated opposite destination");
                require(Arrays.stream(entities).anyMatch(entity -> entity.getUniqueId().equals(ordinary)),
                    "untagged wolf was removed during recovery");
                probe.getLogger().info("TINKER_FOLIA_TEMPORARY_RECOVERY_PASS index=" + index
                    + " restart=true; exact lever and lava restored; replacement and untagged wolf preserved; tagged wolf removed");
                done.complete(null);
            } catch (Throwable failure) { done.completeExceptionally(failure); }
        }, 20);
    }

    private static Wolf spawnWolf(Location point) {
        require(Bukkit.isOwnedByCurrentRegion(point), "wolf fixture outside owner");
        return point.getWorld().spawn(point, Wolf.class, wolf -> {
            wolf.setAI(false);
            wolf.setGravity(false);
            wolf.setInvulnerable(true);
            wolf.setPersistent(true);
            wolf.setRemoveWhenFarAway(false);
        });
    }

    private static void containLava(Block block) {
        for (BlockFace side : new BlockFace[] {BlockFace.DOWN, BlockFace.NORTH, BlockFace.SOUTH, BlockFace.EAST, BlockFace.WEST}) {
            Block wall = block.getRelative(side);
            require(Bukkit.isOwnedByCurrentRegion(wall.getLocation()), "lava fixture wall outside owner");
            wall.setType(Material.STONE, false);
        }
    }

    private static Path receipt(JavaPlugin probe, int index) {
        return probe.getDataFolder().toPath().resolve("temporary-state-" + index + ".properties");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
