package io.github.wickidcow.validation;

import io.github.sefiraat.slimetinker.items.Guide;
import io.github.sefiraat.slimetinker.events.PlayerDamagedEvents;
import io.github.sefiraat.slimetinker.events.friend.EventFriend;
import io.github.sefiraat.slimetinker.events.friend.TraitEventType;
import io.github.sefiraat.slimetinker.items.templates.ArmourDefinition;
import io.github.sefiraat.slimetinker.items.templates.ToolDefinition;
import io.github.sefiraat.slimetinker.utils.Ids;
import io.github.sefiraat.slimetinker.utils.ItemUtils;
import io.github.sefiraat.slimetinker.utils.Keys;
import io.github.sefiraat.slimetinker.utils.OwnedItemPulls;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import me.mrCookieSlime.CSCoreLibPlugin.general.Inventory.ClickAction;
import me.mrCookieSlime.Slimefun.api.BlockStorage;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.damage.DamageSource;
import org.bukkit.damage.DamageType;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Arrow;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Files;
import java.util.Arrays;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/** Real connected players exercise native owner callbacks; test worlds are disposable. */
public final class PlayerGameplayProbe implements Listener {
    private final Set<UUID> cancelledPlayers = ConcurrentHashMap.newKeySet();
    private final Set<UUID> cancelledTeleports = ConcurrentHashMap.newKeySet();

    public static CompletableFuture<Void> exercise(JavaPlugin probe, Location a, Location b, boolean restart) {
        Player first = Bukkit.getPlayerExact("TinkerProbeA");
        Player second = Bukkit.getPlayerExact("TinkerProbeB");
        require(first != null && second != null, "two actual protocol clients are required");
        PlayerGameplayProbe controls = new PlayerGameplayProbe();
        Bukkit.getPluginManager().registerEvents(controls, probe);
        return CompletableFuture.allOf(
            controls.player(probe, first, a, b, restart),
            controls.player(probe, second, b, a, restart)
        ).thenCompose(nothing -> Boolean.getBoolean("tinker.probe.doctorMonitor")
            ? DoctorMonitorProbe.exercise(probe, first, second) : CompletableFuture.completedFuture(null))
            .whenComplete((nothing, failure) -> HandlerList.unregisterAll(controls));
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void denyDamage(EntityDamageByEntityEvent event) {
        if (cancelledPlayers.contains(event.getEntity().getUniqueId())) event.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void denyTeleport(PlayerTeleportEvent event) {
        if (cancelledTeleports.contains(event.getPlayer().getUniqueId())) event.setCancelled(true);
    }

    private CompletableFuture<Void> player(JavaPlugin probe, Player player, Location home,
                                            Location foreign, boolean restart) {
        Location destination = home.clone().add(4, 0, 4);
        CompletableFuture<Void> moved = new CompletableFuture<>();
        onPlayer(probe, player, current -> {
            current.setGameMode(GameMode.SURVIVAL);
            current.setInvulnerable(true);
            current.setGravity(false);
            current.setAllowFlight(true);
            current.setFlying(true);
            current.teleportAsync(destination).whenComplete((success, failure) -> {
                if (failure != null) moved.completeExceptionally(failure);
                else if (!Boolean.TRUE.equals(success)) moved.completeExceptionally(new IllegalStateException("client move refused"));
                else moved.complete(null);
            });
        }).exceptionally(failure -> { moved.completeExceptionally(failure); return null; });
        return moved.thenCompose(nothing -> onPlayer(probe, player, current -> {
            require(Bukkit.isOwnedByCurrentRegion(current), "player callback outside owner");
            require(!Bukkit.isOwnedByCurrentRegion(foreign), "players do not occupy distinct native regions");
            try {
                var receipt = probe.getDataFolder().toPath().resolve("player-" + current.getUniqueId() + ".bin");
                if (restart) {
                    ItemStack saved = current.getInventory().getItem(5);
                    // Compound key order may change between JVMs. Native equality
                    // checks the complete component map (including typed PDC) and
                    // count after decoding the original in this same server.
                    ItemStack expected = ItemStack.deserializeBytes(Files.readAllBytes(receipt));
                    require(saved != null && saved.getAmount() == expected.getAmount() && saved.equals(expected),
                        "saved player item components/count changed across server restart");
                } else {
                    current.getInventory().clear();
                    ItemStack sentinel = Guide.PICKAXE.getStack(new ToolDefinition(
                        Ids.HEAD, Ids.PICKAXE, Ids.IRON, Ids.STRING, Ids.SOLDER));
                    require(ItemUtils.cannotDrop(sentinel), "native retained item fixture missing protected trait");
                    current.getInventory().setItem(5, sentinel);
                    Files.createDirectories(probe.getDataFolder().toPath());
                    Files.write(receipt, sentinel.serializeAsBytes());
                }
                verifyDamage(probe, current);
            } catch (Exception failure) { throw new IllegalStateException(failure); }
        })).thenCompose(nothing -> verifyMenu(probe, player, destination.clone().add(0, 0, 1)))
            .thenCompose(nothing -> verifyRecall(probe, player, destination))
            .thenCompose(nothing -> verifyDeniedRecall(probe, player))
            .thenCompose(nothing -> LapisDropProbe.exercise(probe, player))
            .thenRun(() -> probe.getLogger().info("TINKER_FOLIA_PLAYER_PASS " + player.getUniqueId()
                + " connected player; separate region; combat cancellation; real menu callback; async movement; restart=" + restart));
    }

    private void verifyDamage(JavaPlugin probe, Player player) {
        Arrow projectile = player.getWorld().spawn(player.getLocation().clone().add(0, 2, 0), Arrow.class);
        try {
            EventFriend projectileHit = new EventFriend(player, TraitEventType.PLAYER_DAMAGED);
            projectileHit.setDamagingEntity(projectile);
            PlayerDamagedEvents.plateOsmium(projectileHit);
        } finally {
            projectile.remove();
        }
        ItemStack helmet = Guide.HELM.getStack(new ArmourDefinition(
            Ids.PLATE, Ids.HELMET, Ids.COPPER, Ids.LEATHER, Ids.IRON));
        player.getInventory().setHelmet(helmet);
        player.getInventory().setItemInMainHand(new ItemStack(Material.AIR));
        ArmorStand attacker = player.getWorld().spawn(player.getLocation().clone().add(1, 0, 0), ArmorStand.class);
        attacker.setGravity(false);
        attacker.setInvulnerable(true);
        try {
            DamageSource source = DamageSource.builder(DamageType.GENERIC).build();
            EntityDamageByEntityEvent allowed = new EntityDamageByEntityEvent(attacker, player,
                EntityDamageEvent.DamageCause.ENTITY_ATTACK, source, 8);
            Bukkit.getPluginManager().callEvent(allowed);
            require(!allowed.isCancelled(), "allowed combat fixture was unexpectedly cancelled");
            require(Math.abs(allowed.getDamage() - 10) < 0.00001,
                "Copper defensive trait did not apply once: " + allowed.getDamage());
            byte[] original = player.getInventory().getHelmet().serializeAsBytes();
            cancelledPlayers.add(player.getUniqueId());
            EntityDamageByEntityEvent denied = new EntityDamageByEntityEvent(attacker, player,
                EntityDamageEvent.DamageCause.ENTITY_ATTACK, source, 8);
            Bukkit.getPluginManager().callEvent(denied);
            require(denied.isCancelled() && denied.getDamage() == 8, "cancelled attack received trait effects");
            require(Arrays.equals(original, player.getInventory().getHelmet().serializeAsBytes()),
                "cancelled combat changed equipment");
        } finally {
            cancelledPlayers.remove(player.getUniqueId());
            player.getInventory().setHelmet(null);
            attacker.remove();
        }
    }

    private static CompletableFuture<Void> verifyMenu(JavaPlugin probe, Player player, Location point) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        onPlayer(probe, player, current -> {
            require(Bukkit.isOwnedByCurrentRegion(point), "workstation must share the player's owner");
            SlimefunItem station = SlimefunItem.getById("TINKERS_MOD_STATION");
            require(station != null, "modification station unavailable");
            if (!BlockStorage.hasBlockInfo(point.getBlock())) {
                point.getBlock().setType(station.getItem().getType(), false);
                BlockStorage.store(point.getBlock(), station.getId());
            }
            awaitMenu(probe, current, point, 0, done);
        }).exceptionally(failure -> { done.completeExceptionally(failure); return null; });
        return done;
    }

    private static void awaitMenu(JavaPlugin probe, Player player, Location point, int attempt,
                                  CompletableFuture<Void> done) {
        player.getScheduler().runDelayed(probe, task -> {
            try {
                require(Bukkit.isOwnedByCurrentRegion(player) && Bukkit.isOwnedByCurrentRegion(point), "menu owner changed");
                var menu = BlockStorage.getInventory(point);
                if (menu == null) {
                    require(attempt < 40, "actual player workstation menu unavailable");
                    awaitMenu(probe, player, point, attempt + 1, done);
                    return;
                }
                ItemStack input = Guide.PICKAXE.getStack(new ToolDefinition(
                    Ids.HEAD, Ids.PICKAXE, Ids.IRON, Ids.STRING, Ids.IRON));
                input.editMeta(meta -> meta.getPersistentDataContainer().set(Keys.ST_MOD_SLOTS, PersistentDataType.INTEGER, 3));
                menu.replaceExistingItem(10, input);
                menu.replaceExistingItem(12, new ItemStack(Material.REDSTONE, 32));
                menu.replaceExistingItem(16, new ItemStack(Material.COBBLESTONE, 64));
                byte[] before = input.serializeAsBytes();
                menu.open(player);
                var handler = menu.getMenuClickHandler(14);
                require(handler != null, "actual craft callback missing");
                handler.onClick(player, 14, menu.getItemInSlot(14), new ClickAction(false, false));
                require(Arrays.equals(before, menu.getItemInSlot(10).serializeAsBytes())
                    && menu.getItemInSlot(12).getAmount() == 32, "full output changed actual player craft inputs");
                menu.replaceExistingItem(16, null);
                handler.onClick(player, 14, menu.getItemInSlot(14), new ClickAction(false, false));
                require(menu.getItemInSlot(16) != null && ItemUtils.isTool(menu.getItemInSlot(16))
                    && menu.getItemInSlot(16).getAmount() == 1, "actual player craft output missing");
                require(empty(menu.getItemInSlot(10)) && empty(menu.getItemInSlot(12)), "actual craft failed ingredient conservation");
                player.closeInventory();
                menu.replaceExistingItem(16, null);
                done.complete(null);
            } catch (Throwable failure) { done.completeExceptionally(failure); }
        }, () -> done.completeExceptionally(new IllegalStateException("player retired during menu")), 5);
    }

    private static CompletableFuture<Void> verifyRecall(JavaPlugin probe, Player player, Location original) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        onPlayer(probe, player, current -> {
            Location target = original.clone().add(2, 0, 0);
            boolean accepted = OwnedItemPulls.teleportOwned(current, target, success -> {
                try {
                    require(success && Bukkit.isOwnedByCurrentRegion(current), "player movement completion is unsafe or failed");
                    require(current.getLocation().distanceSquared(target) < 0.01, "player teleport destination differs");
                    done.complete(null);
                } catch (Throwable failure) { done.completeExceptionally(failure); }
            });
            require(accepted, "player ability movement was rejected");
        }).exceptionally(failure -> { done.completeExceptionally(failure); return null; });
        return done;
    }

    private CompletableFuture<Void> verifyDeniedRecall(JavaPlugin probe, Player player) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        onPlayer(probe, player, current -> {
            Location before = current.getLocation();
            cancelledTeleports.add(current.getUniqueId());
            require(OwnedItemPulls.teleportOwned(current, before.clone().add(2, 0, 0), success -> {
                try {
                    require(!success && Bukkit.isOwnedByCurrentRegion(current), "cancelled player movement succeeded");
                    require(current.getLocation().equals(before), "cancelled teleport moved the player");
                    done.complete(null);
                } catch (Throwable failure) { done.completeExceptionally(failure); }
                finally { cancelledTeleports.remove(current.getUniqueId()); }
            }), "cancelled movement did not reach its protected callback");
        }).exceptionally(failure -> { done.completeExceptionally(failure); return null; });
        return done;
    }

    static CompletableFuture<Void> onPlayer(JavaPlugin probe, Player player, Consumer<Player> action) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        if (!player.getScheduler().execute(probe, () -> {
            try {
                require(Bukkit.isOwnedByCurrentRegion(player) && player.isOnline(), "player unavailable or unowned");
                action.accept(player);
                done.complete(null);
            } catch (Throwable failure) { done.completeExceptionally(failure); }
        }, () -> done.completeExceptionally(new IllegalStateException("player retired")), 1)) {
            done.completeExceptionally(new IllegalStateException("player schedule rejected"));
        }
        return done;
    }

    private static boolean empty(ItemStack stack) {
        return stack == null || stack.getType().isAir() || stack.getAmount() == 0;
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
