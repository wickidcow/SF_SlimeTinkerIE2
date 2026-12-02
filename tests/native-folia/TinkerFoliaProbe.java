package io.github.wickidcow.validation;

import io.github.sefiraat.slimetinker.utils.OwnedItemPulls;
import io.github.sefiraat.slimetinker.utils.OwnedParticles;
import io.github.sefiraat.slimetinker.utils.TemporaryPower;
import io.github.sefiraat.slimetinker.utils.OwnedMenus;
import io.github.sefiraat.slimetinker.utils.OwnedBlocks;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import me.mrCookieSlime.Slimefun.api.BlockStorage;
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
            verifyMetricsDispatcher();
            World world = Bukkit.getWorld("tinker-folia-probe");
            require(world != null, "disposable world missing");
            Location a = new Location(world, 8.5, 80, 8.5);
            Location b = new Location(world, 16392.5, 80, 8.5);
            require(args.length == 1 && (args[0].equals("seed") || args[0].equals("restart")), "invalid stage");
            boolean restart = args[0].equals("restart");
            // Keep both widely separated chunks loaded before testing ownership.
            CompletableFuture<Void> first = ticket(a);
            CompletableFuture<Void> second = ticket(b);
            CompletableFuture.allOf(first, second).whenComplete((ignored, error) -> {
                if (error != null) { fail(error); return; }
                awaitSeparateRegions(a, b, 0, restart);
            });
        } catch (Throwable failure) { fail(failure); }
        return true;
    }

    private void verifyMetricsDispatcher() throws ReflectiveOperationException {
        var addon = Bukkit.getPluginManager().getPlugin("SlimeTinker");
        var metricsField = addon.getClass().getDeclaredField("metrics");
        metricsField.setAccessible(true);
        Object metrics = metricsField.get(addon);
        require(metrics != null, "metrics lifecycle handle missing");
        var baseField = metrics.getClass().getDeclaredField("metricsBase");
        baseField.setAccessible(true);
        Object base = baseField.get(metrics);
        var submitField = base.getClass().getDeclaredField("submitTaskConsumer");
        submitField.setAccessible(true);
        require(submitField.get(base) == null, "metrics selected unsupported Bukkit scheduler on Folia");
        getLogger().info("TINKER_FOLIA_METRICS_PASS Folia dispatcher selected; external reporting disabled in fixture");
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

    private void awaitSeparateRegions(Location a, Location b, int attempt, boolean restart) {
        Bukkit.getRegionScheduler().runDelayed(this, a, task -> {
            try {
                require(Bukkit.isOwnedByCurrentRegion(a), "origin callback outside owner");
                if (Bukkit.isOwnedByCurrentRegion(b)) {
                    if (attempt >= 20) throw new IllegalStateException("regions never separated after 400 ticks");
                    awaitSeparateRegions(a, b, attempt + 1, restart);
                    return;
                }
                Bukkit.getRegionScheduler().execute(this, b, () -> {
                    try {
                        require(Bukkit.isOwnedByCurrentRegion(b), "destination callback outside owner");
                        if (Bukkit.isOwnedByCurrentRegion(a)) {
                            if (attempt >= 20) throw new IllegalStateException("destination still owns origin");
                            awaitSeparateRegions(a, b, attempt + 1, restart);
                            return;
                        }
                        getLogger().info("TINKER_FOLIA_DISTINCT_REGIONS origin=" + a + " destination=" + b);
                        Bukkit.getRegionScheduler().execute(this, a, () -> {
                            try {
                                if (restart) verifySmelteries(a, b, true);
                                else exercise(a, b);
                            } catch (Throwable failure) { fail(failure); }
                        });
                    } catch (Throwable failure) { fail(failure); }
                });
            } catch (Throwable failure) { fail(failure); }
        }, 20);
    }

    private void exercise(Location a, Location b) {
        require(Bukkit.isOwnedByCurrentRegion(a), "origin ownership");
        require(!Bukkit.isOwnedByCurrentRegion(b), "probe requires distinct regions");
        require(OwnedBlocks.loadedRayWindow(a, a.clone().add(2, 0, 2)), "loaded local ray rejected");
        require(!OwnedBlocks.loadedRayWindow(a, b), "foreign ray accepted");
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
                getLogger().info("TINKER_FOLIA_ITEM_PASS exact item bytes after async movement");
                verifySmelteries(a, b, false);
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

    private void verifySmelteries(Location a, Location b, boolean restart) {
        CompletableFuture<Void> first = smeltery(a.clone().add(2, 0, 0), 1, restart);
        CompletableFuture<Void> second = smeltery(b.clone().add(2, 0, 0), 2, restart);
        CompletableFuture<Void> modifiersA = ModifierConservationProbe.exercise(this, a.clone().add(0, 0, 4));
        CompletableFuture<Void> modifiersB = ModifierConservationProbe.exercise(this, b.clone().add(0, 0, 4));
        CompletableFuture<Void> swapsA = EntitySwapProbe.exercise(this, a.clone().add(0, 3, 6));
        CompletableFuture<Void> swapsB = EntitySwapProbe.exercise(this, b.clone().add(0, 3, 6));
        CompletableFuture<Void> players = PlayerGameplayProbe.exercise(this, a, b, restart);
        CompletableFuture<Void> temporaryA = TemporaryRecoveryProbe.exercise(this, a.clone().add(-4, 0, -4), 1, restart);
        CompletableFuture<Void> temporaryB = TemporaryRecoveryProbe.exercise(this, b.clone().add(-4, 0, -4), 2, restart);
        CompletableFuture<Void> unloadA = TemporaryUnloadProbe.exercise(this, a, 1, restart);
        CompletableFuture<Void> unloadB = TemporaryUnloadProbe.exercise(this, b, 2, restart);
        CompletableFuture.allOf(first, second, modifiersA, modifiersB, swapsA, swapsB, players, temporaryA, temporaryB, unloadA, unloadB).whenComplete((ignored, failure) -> {
            if (failure != null) { fail(failure); return; }
            finish("PASS", restart
                ? "distinct owners; persisted player items and smelteries; exact temporary-state recovery; real chunk unload/load; protected crafting and movement after restart"
                : "distinct owners; real player combat/crafting/movement; six guarded swap outcomes; exact item bytes; independent smelteries; durable temporary-state journals; real chunk unload/load");
        });
    }

    private CompletableFuture<Void> smeltery(Location point, int index, boolean restart) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        Bukkit.getRegionScheduler().execute(this, point, () -> {
            try {
                require(Bukkit.isOwnedByCurrentRegion(point), "smeltery outside region");
                // Register a real controller in the disposable core database.
                Block block = point.getBlock();
                if (!restart) {
                    require(!BlockStorage.hasBlockInfo(block), "existing seed controller");
                    SlimefunItem controller = SlimefunItem.getById("SMELTERY_CONTROLLER");
                    require(controller != null, "controller item missing");
                    block.setType(controller.getItem().getType(), false);
                    BlockStorage.store(block, controller.getId());
                }
                awaitMenu(point, index, restart, 0, done);
            } catch (Throwable failure) { done.completeExceptionally(failure); }
        });
        return done;
    }

    private void awaitMenu(Location point, int index, boolean restart, int attempt, CompletableFuture<Void> done) {
        Bukkit.getRegionScheduler().runDelayed(this, point, task -> {
            try {
                require(Bukkit.isOwnedByCurrentRegion(point), "menu outside owner");
                var menu = BlockStorage.getInventory(point);
                if (menu == null) {
                    require(attempt < 40, "controller menu unavailable");
                    awaitMenu(point, index, restart, attempt + 1, done);
                    return;
                }
                require("SMELTERY_CONTROLLER".equals(BlockStorage.getLocationInfo(point, "id")), "controller ID changed");
                int expectedBefore = restart ? 250 : 0;
                int expectedOutput = restart ? 1 : 0;
                String lava = BlockStorage.getLocationInfo(point, "tnk-lava-level");
                require((lava == null ? 0 : Integer.parseInt(lava)) == expectedBefore, "saved lava mismatch");
                ItemStack output = menu.getItemInSlot(16);
                require(expectedOutput == 0 ? output == null || output.getType().isAir()
                    : output != null && output.getType() == Material.BUCKET && output.getAmount() == expectedOutput,
                    "saved bucket mismatch");
                ItemStack sentinel = menu.getItemInSlot(36);
                if (restart) {
                    byte[] original = Files.readAllBytes(getDataFolder().toPath().resolve("cast-" + index + ".bin"));
                    require(sentinel != null && java.util.Arrays.equals(original, sentinel.serializeAsBytes()), "saved cast changed");
                } else {
                    ItemStack full = new ItemStack(Material.COBBLESTONE, 64);
                    menu.replaceExistingItem(16, full);
                    byte[] blocked = menu.getItemInSlot(16).serializeAsBytes();
                    require(!OwnedMenus.insertOutput(menu, new ItemStack(Material.BUCKET), 16), "full output accepted");
                    require(java.util.Arrays.equals(blocked, menu.getItemInSlot(16).serializeAsBytes()), "blocked output changed");
                    menu.replaceExistingItem(16, null);
                    require(OwnedMenus.insertOutput(menu, new ItemStack(Material.BUCKET), 16), "empty output rejected");
                    require(menu.getItemInSlot(16).getType() == Material.BUCKET && menu.getItemInSlot(16).getAmount() == 1, "output quantity");
                    menu.replaceExistingItem(16, null);
                    ItemStack receipt = new ItemStack(Material.DIAMOND, index + 2);
                    var meta = receipt.getItemMeta();
                    meta.getPersistentDataContainer().set(new org.bukkit.NamespacedKey(this, "cast-receipt"),
                        org.bukkit.persistence.PersistentDataType.INTEGER, index);
                    receipt.setItemMeta(meta);
                    menu.replaceExistingItem(36, receipt);
                    Files.createDirectories(getDataFolder().toPath());
                    Files.write(getDataFolder().toPath().resolve("cast-" + index + ".bin"), receipt.serializeAsBytes());
                }
                menu.replaceExistingItem(10, new ItemStack(Material.LAVA_BUCKET));
                awaitProcessing(point, index, expectedBefore + 250, expectedOutput + 1, 0, done);
            } catch (Throwable failure) { done.completeExceptionally(failure); }
        }, 10);
    }

    private void awaitProcessing(Location point, int index, int lava, int buckets, int attempt, CompletableFuture<Void> done) {
        Bukkit.getRegionScheduler().runDelayed(this, point, task -> {
            try {
                require(Bukkit.isOwnedByCurrentRegion(point), "ticker verification outside owner");
                var menu = BlockStorage.getInventory(point);
                require(menu != null, "controller disappeared");
                String saved = BlockStorage.getLocationInfo(point, "tnk-lava-level");
                ItemStack input = menu.getItemInSlot(10);
                ItemStack output = menu.getItemInSlot(16);
                if (!String.valueOf(lava).equals(saved) || (input != null && !input.getType().isAir() && input.getAmount() > 0)) {
                    require(attempt < 60, "native smeltery ticker did not consume bucket");
                    awaitProcessing(point, index, lava, buckets, attempt + 1, done);
                    return;
                }
                require(output != null && output.getType() == Material.BUCKET && output.getAmount() == buckets,
                    "bucket conservation failed");
                byte[] original = Files.readAllBytes(getDataFolder().toPath().resolve("cast-" + index + ".bin"));
                require(java.util.Arrays.equals(original, menu.getItemInSlot(36).serializeAsBytes()), "unrelated slot changed");
                getLogger().info("TINKER_FOLIA_SMELTERY_PASS index=" + index + " lava=" + lava + " buckets=" + buckets);
                done.complete(null);
            } catch (Throwable failure) { done.completeExceptionally(failure); }
        }, 10);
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
