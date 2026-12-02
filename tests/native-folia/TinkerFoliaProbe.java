package io.github.wickidcow.validation;

import io.github.sefiraat.slimetinker.utils.OwnedItemPulls;
import io.github.sefiraat.slimetinker.utils.OwnedParticles;
import io.github.sefiraat.slimetinker.utils.TemporaryPower;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.block.data.FaceAttachable;
import org.bukkit.block.data.type.Switch;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Item;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Files;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

public final class TinkerFoliaProbe extends JavaPlugin {
    private final AtomicBoolean started = new AtomicBoolean();
    private final AtomicBoolean finished = new AtomicBoolean();

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof ConsoleCommandSender) || !started.compareAndSet(false, true)) return false;
        try {
            require(Bukkit.getName().equalsIgnoreCase("Folia"), "not native Folia");
            require(Bukkit.getMinecraftVersion().equals("26.3"), "wrong Minecraft");
            require(Bukkit.getPluginManager().isPluginEnabled("SlimeTinker"), "addon not enabled");
            require(Bukkit.getPluginManager().isPluginEnabled("Slimefun"), "core not enabled");
            World world = Bukkit.getWorld("tinker-folia-probe");
            require(world != null, "disposable world missing");
            Location a = new Location(world, 8.5, 80, 8.5);
            Location b = new Location(world, 16392.5, 80, 8.5);
            // Keep both widely separated chunks loaded before testing ownership.
            CompletableFuture<Void> first = ticket(a);
            CompletableFuture<Void> second = ticket(b);
            CompletableFuture.allOf(first, second).whenComplete((ignored, error) -> {
                if (error != null) { fail(error); return; }
                awaitSeparateRegions(a, b, 0);
            });
        } catch (Throwable failure) { fail(failure); }
        return true;
    }

    private CompletableFuture<Void> ticket(Location point) {
        CompletableFuture<Void> ready = new CompletableFuture<>();
        World world = point.getWorld();
        world.getChunkAtAsync(point.getBlockX() >> 4, point.getBlockZ() >> 4, true)
            .whenComplete((chunk, failure) -> {
                if (failure != null) { ready.completeExceptionally(failure); return; }
                Bukkit.getRegionScheduler().execute(this, point, () -> {
                    try {
                        require(Bukkit.isOwnedByCurrentRegion(point), "ticket outside owner");
                        chunk.addPluginChunkTicket(this);
                        ready.complete(null);
                    } catch (Throwable error) { ready.completeExceptionally(error); }
                });
            });
        return ready;
    }

    private void awaitSeparateRegions(Location a, Location b, int attempt) {
        Bukkit.getRegionScheduler().runDelayed(this, a, task -> {
            try {
                require(Bukkit.isOwnedByCurrentRegion(a), "origin callback outside owner");
                if (Bukkit.isOwnedByCurrentRegion(b)) {
                    if (attempt >= 20) throw new IllegalStateException("regions never separated after 400 ticks");
                    awaitSeparateRegions(a, b, attempt + 1);
                    return;
                }
                Bukkit.getRegionScheduler().execute(this, b, () -> {
                    try {
                        require(Bukkit.isOwnedByCurrentRegion(b), "destination callback outside owner");
                        if (Bukkit.isOwnedByCurrentRegion(a)) {
                            if (attempt >= 20) throw new IllegalStateException("destination still owns origin");
                            awaitSeparateRegions(a, b, attempt + 1);
                            return;
                        }
                        getLogger().info("TINKER_FOLIA_DISTINCT_REGIONS origin=" + a + " destination=" + b);
                        Bukkit.getRegionScheduler().execute(this, a, () -> {
                            try { exercise(a, b); } catch (Throwable failure) { fail(failure); }
                        });
                    } catch (Throwable failure) { fail(failure); }
                });
            } catch (Throwable failure) { fail(failure); }
        }, 20);
    }

    private void exercise(Location a, Location b) {
        require(Bukkit.isOwnedByCurrentRegion(a), "origin ownership");
        require(!Bukkit.isOwnedByCurrentRegion(b), "probe requires distinct regions");
        Block block = a.clone().add(0, -2, 0).getBlock();
        block.getRelative(0, -1, 0).setType(Material.STONE, false);
        Switch lever = (Switch) Material.LEVER.createBlockData();
        lever.setAttachedFace(FaceAttachable.AttachedFace.FLOOR);
        lever.setPowered(false);
        block.setBlockData(lever, false);
        BlockData original = block.getBlockData();
        Location point = block.getLocation();
        var one = TemporaryPower.acquire(point);
        var two = TemporaryPower.acquire(point);
        require(one != null && two != null, "overlap acquisition");
        require(((Switch) block.getBlockData()).isPowered(), "power not applied");
        TemporaryPower.release(one);
        require(((Switch) block.getBlockData()).isPowered(), "premature restoration");
        TemporaryPower.release(two);
        require(original.equals(block.getBlockData()), "original state not restored");
        var changed = TemporaryPower.acquire(point);
        require(changed != null, "second acquisition");
        block.setType(Material.STONE, false);
        TemporaryPower.release(changed);
        require(block.getType() == Material.STONE, "replacement overwritten");
        require(TemporaryPower.acquire(b) == null, "foreign block accepted");
        getLogger().info("TINKER_FOLIA_REDSTONE_PASS overlap, restoration, replacement, foreign rejection");

        ItemStack stack = new ItemStack(Material.DIAMOND, 7);
        var meta = stack.getItemMeta();
        meta.getPersistentDataContainer().set(new org.bukkit.NamespacedKey(this, "receipt"),
            org.bukkit.persistence.PersistentDataType.STRING, "native-folia-exact-stack");
        stack.setItemMeta(meta);
        byte[] before = stack.serializeAsBytes();
        Item item = a.getWorld().dropItem(a, stack);
        item.setGravity(false);
        item.setPickupDelay(Integer.MAX_VALUE);
        OwnedParticles.spawn(Particle.HEART, b, 1);
        // Register observation while the item is still owned. Folia can detach it
        // synchronously during teleportAsync; no further direct access is safe.
        var observer = item.getScheduler().runAtFixedRate(this, task -> {
            try {
                require(Bukkit.isOwnedByCurrentRegion(item), "item callback outside owner");
                if (item.getLocation().distanceSquared(b) > 1) return;
                require(!Bukkit.isOwnedByCurrentRegion(a), "arrival is not a foreign region");
                require(java.util.Arrays.equals(before, item.getItemStack().serializeAsBytes()), "item bytes changed");
                task.cancel();
                item.remove();
                finish("PASS", "distinct regions; overlapping redstone and replacement; exact item bytes after async move");
            } catch (Throwable failure) { task.cancel(); fail(failure); }
        }, () -> fail(new IllegalStateException("item retired before proof")), 1, 5);
        require(observer != null, "item observation rejected");
        require(Bukkit.isOwnedByCurrentRegion(item), "initial item owner");
        OwnedItemPulls.pullOwned(item, b, false);
        if (Bukkit.isOwnedByCurrentRegion(item)) {
            OwnedItemPulls.pullOwned(item, b, false);
            getLogger().info("TINKER_FOLIA_DUPLICATE_ATTEMPT owned");
        } else {
            getLogger().info("TINKER_FOLIA_DUPLICATE_SKIPPED entity detached during async move");
        }
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }

    private void fail(Throwable failure) {
        getLogger().log(java.util.logging.Level.SEVERE, "Folia probe failure", failure);
        finish("FAIL", failure.toString());
    }

    private void finish(String result, String message) {
        if (!finished.compareAndSet(false, true)) return;
        try {
            Files.createDirectories(getDataFolder().toPath());
            Files.writeString(getDataFolder().toPath().resolve(result + ".txt"), message + "\n");
            getLogger().info("TINKER_FOLIA_PROBE_" + result + " " + message);
        } catch (Exception failure) { throw new IllegalStateException(failure); }
    }
}
