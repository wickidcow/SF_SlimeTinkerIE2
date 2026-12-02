package io.github.wickidcow.validation;

import io.github.sefiraat.slimetinker.items.Guide;
import io.github.sefiraat.slimetinker.items.templates.ToolDefinition;
import io.github.sefiraat.slimetinker.utils.Ids;
import io.github.sefiraat.slimetinker.utils.Keys;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Cow;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Real attributed cow death exercises the registered listener and native drop creation. */
public final class LapisDropProbe implements Listener {
    private final NamespacedKey marker;
    private final UUID victim;
    private final ItemStack full;
    private final ItemStack small;
    private final List<ItemStack> spawned = new ArrayList<>();
    private boolean deathObserved;
    private Throwable failure;

    private LapisDropProbe(JavaPlugin probe, Cow cow) {
        marker = new NamespacedKey(probe, "lapis-drop-receipt");
        victim = cow.getUniqueId();
        full = receipt(Material.DIAMOND, 19, "full");
        small = receipt(Material.GOLD_INGOT, 4, "small");
    }

    /** Compose after the player's other inventory work, before the player's overall success receipt. */
    public static CompletableFuture<Void> exercise(JavaPlugin probe, Player player) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        boolean accepted = player.getScheduler().execute(probe, () -> {
            Cow cow = null;
            LapisDropProbe controls = null;
            ItemStack previous = null;
            boolean restoreHand = false;
            Throwable error = null;
            try {
                require(Bukkit.isOwnedByCurrentRegion(player), "Lapis player outside owner");
                previous = player.getInventory().getItemInMainHand();
                restoreHand = true;
                Location point = player.getLocation().clone().add(0, 2, 0);
                require(Bukkit.isOwnedByCurrentRegion(point), "Lapis cow spawn outside owner");
                cow = point.getWorld().spawn(point, Cow.class, entity -> {
                    entity.setAI(false);
                    entity.setGravity(false);
                });
                controls = new LapisDropProbe(probe, cow);
                Bukkit.getPluginManager().registerEvents(controls, probe);
                ItemStack tool = Guide.PICKAXE.getStack(new ToolDefinition(
                    Ids.HEAD, Ids.PICKAXE, Ids.IRON, Ids.STRING, Ids.IRON));
                tool.editMeta(meta -> meta.getPersistentDataContainer().set(Keys.ST_MOD_LEVEL_LAPIS,
                    PersistentDataType.INTEGER, 2));
                player.getInventory().setItemInMainHand(tool);
                cow.damage(1_000, player);
                controls.verify();
                probe.getLogger().info("TINKER_FOLIA_LAPIS_DROPS_PASS " + player.getUniqueId()
                    + " native cow death; exact cloned name/PDC; original19+bonus3; small4 unchanged; native item spawns");
            } catch (Throwable failure) { error = failure; }
            finally {
                if (restoreHand && Bukkit.isOwnedByCurrentRegion(player)) player.getInventory().setItemInMainHand(previous);
                if (controls != null) HandlerList.unregisterAll(controls);
                if (cow != null && Bukkit.isOwnedByCurrentRegion(cow) && cow.isValid()) cow.remove();
            }
            if (error == null) done.complete(null);
            else done.completeExceptionally(error);
        }, () -> done.completeExceptionally(new IllegalStateException("Lapis fixture player retired")), 1);
        if (!accepted) done.completeExceptionally(new IllegalStateException("Lapis fixture scheduling refused"));
        return done;
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void seedDrops(EntityDeathEvent event) {
        if (!event.getEntity().getUniqueId().equals(victim)) return;
        event.getDrops().clear();
        event.getDrops().add(full.clone());
        event.getDrops().add(small.clone());
        event.setDroppedExp(0);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void verifyDrops(EntityDeathEvent event) {
        if (!event.getEntity().getUniqueId().equals(victim)) return;
        try {
            List<ItemStack> receipts = event.getDrops().stream().filter(this::ours).toList();
            require(receipts.size() == 3, "Lapis death list must contain two originals and exactly one bonus");
            ItemStack bonus = full.clone();
            bonus.setAmount(3);
            for (ItemStack expected : List.of(full, small, bonus)) {
                require(receipts.stream().filter(item -> Arrays.equals(item.serializeAsBytes(), expected.serializeAsBytes())).count() == 1,
                    "Lapis death list changed original or cloned metadata/quantity");
            }
            deathObserved = true;
        } catch (Throwable error) { failure = error; }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void observeNativeSpawn(ItemSpawnEvent event) {
        ItemStack item = event.getEntity().getItemStack();
        if (!ours(item)) return;
        spawned.add(item.clone());
        // The native spawn path was reached. Keep this disposable receipt out of player inventories.
        event.setCancelled(true);
    }

    private void verify() {
        if (failure != null) throw new IllegalStateException("Lapis death event verification failed", failure);
        require(deathObserved, "registered Lapis listener did not complete a native attributed death");
        int fullAmount = 0;
        int smallAmount = 0;
        for (ItemStack item : spawned) {
            ItemStack normalized = item.clone();
            String tag = item.getItemMeta().getPersistentDataContainer().get(marker, PersistentDataType.STRING);
            ItemStack expected = tag.equals(victim + ":full") ? full : small;
            normalized.setAmount(expected.getAmount());
            require(Arrays.equals(normalized.serializeAsBytes(), expected.serializeAsBytes()),
                "native drop spawn changed cloned item metadata");
            if (expected == full) fullAmount += item.getAmount();
            else smallAmount += item.getAmount();
        }
        require(fullAmount == 22 && smallAmount == 4, "native death drop quantities were not conserved");
    }

    private ItemStack receipt(Material material, int amount, String label) {
        ItemStack stack = new ItemStack(material, amount);
        stack.editMeta(meta -> {
            meta.displayName(Component.text("Native Lapis " + label));
            meta.getPersistentDataContainer().set(marker, PersistentDataType.STRING, victim + ":" + label);
        });
        return stack;
    }

    private boolean ours(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        String tag = item.getItemMeta().getPersistentDataContainer().get(marker, PersistentDataType.STRING);
        return tag != null && tag.startsWith(victim + ":");
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
