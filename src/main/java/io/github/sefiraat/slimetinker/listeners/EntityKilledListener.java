package io.github.sefiraat.slimetinker.listeners;

import io.github.sefiraat.slimetinker.events.friend.EventChannels;
import io.github.sefiraat.slimetinker.events.friend.EventFriend;
import io.github.sefiraat.slimetinker.events.friend.TraitEventType;
import io.github.sefiraat.slimetinker.modifiers.Modifications;
import io.github.sefiraat.slimetinker.utils.EntityUtils;
import io.github.sefiraat.slimetinker.utils.Experience;
import io.github.sefiraat.slimetinker.utils.ItemUtils;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.ChestedHorse;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.ItemStack;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.List;
import java.util.Map;

import static io.github.sefiraat.slimetinker.events.friend.EventChannels.checkArmour;
import static io.github.sefiraat.slimetinker.events.friend.EventChannels.checkTool;
import static io.github.sefiraat.slimetinker.events.friend.EventChannels.settlePotionEffects;

public class EntityKilledListener implements Listener {

    protected final Map<UUID, List<ItemStack>> heldItems = new ConcurrentHashMap<>();

    @SuppressWarnings("unused")
    @EventHandler
    public void onPlayerDeath(PlayerDeathEvent event) {
        Player p = event.getEntity();
        if (!Bukkit.isOwnedByCurrentRegion(p)) return;
        List<ItemStack> list = new ArrayList<>();
        List<ItemStack> previous = heldItems.get(p.getUniqueId());
        if (previous != null) list.addAll(previous);
        // Remove only the actual protected drops from this death, not equal
        // stacks from a previous death.
        event.getDrops().removeIf(item -> {
            if (!ItemUtils.cannotDrop(item)) return false;
            list.add(item.clone());
            return true;
        });
        if (!list.isEmpty()) heldItems.put(p.getUniqueId(), list);

    }

    @SuppressWarnings("unused")
    @EventHandler
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Player p = event.getPlayer();
        if (!Bukkit.isOwnedByCurrentRegion(p)) return;
        List<ItemStack> pending = heldItems.remove(p.getUniqueId());
        if (pending == null) return;
        List<ItemStack> overflow = new ArrayList<>();
        for (ItemStack i : pending) {
            overflow.addAll(p.getInventory().addItem(i.clone()).values());
        }
        // Protected items must not be lost or dropped because the inventory is full.
        if (!overflow.isEmpty()) heldItems.put(p.getUniqueId(), overflow);
    }

    @SuppressWarnings("unused")
    @EventHandler
    public void onEntityDeath(EntityDeathEvent event) {
        LivingEntity dyingEntity = event.getEntity();

        if (!Bukkit.isOwnedByCurrentRegion(dyingEntity) || dyingEntity.getKiller() == null || isInvalidEvent(event)) {
            return;
        }

        Player player = dyingEntity.getKiller();
        if (player == null || !Bukkit.isOwnedByCurrentRegion(player)) return;
        ItemStack heldItem = player.getInventory().getItemInMainHand();

        EventFriend friend = new EventFriend(player, TraitEventType.ENTITY_DAMAGED);

        friend.setDamagedEntity(dyingEntity);

        // Properties
        checkTool(friend);
        checkArmour(friend);

        if (friend.isActionTaken()) {
            // Mods
            modChecks(event, heldItem);

            // Settle
            settlePotionEffects(friend);
            int rawExp = event.getDroppedExp();
            event.setDroppedExp((int) Math.ceil(event.getDroppedExp() * friend.getPlayerExpMod()));
            if (event.getDroppedExp() > 0 && friend.isMetalCheck()) {
                Experience.addExp(heldItem, (int) Math.ceil(event.getDroppedExp() / 10D), player, true);
                event.setDroppedExp(0);
            } else {
                EventChannels.provideKillExp(friend, rawExp);
            }
        }
    }


    private void modChecks(EntityDeathEvent event, ItemStack heldItem) {
        modCheckLapis(event, heldItem);
    }

    private void modCheckLapis(EntityDeathEvent event, ItemStack heldItem) {
        Map<String, Integer> modLevels = Modifications.getAllModLevels(heldItem);

        if (!modLevels.containsKey(Material.LAPIS_LAZULI.toString())) { // The tools must have the lapis mod
            return;
        }

        /*
         We do not want to increase the chest drop of a ChestedHorse
         This is a bad fix but a better one needs to await the change to how mods work before
         being suitable.
         */
        if (event.getEntity() instanceof ChestedHorse || event.getEntity() instanceof Player) {
            return;
        }

        int lapisLevel = modLevels.get(Material.LAPIS_LAZULI.toString());

        LivingEntity entity = event.getEntity();

        for (ItemStack drop : event.getDrops()) {
            int additionalAmount = (int) Math.floor(drop.getAmount() * (lapisLevel * 0.1));
            if (additionalAmount > 0) {
                ItemStack additionalDrop = new ItemStack(drop.getType());
                additionalDrop.setAmount(additionalAmount);
                Location location = entity.getLocation().clone().add(0.5, 0.5, 0.5);
                entity.getWorld().dropItemNaturally(location, additionalDrop);
                Particle.DustOptions dustOptions = new Particle.DustOptions(Color.BLUE, 2);
                entity.getWorld().spawnParticle(Particle.DUST, location, 10, 0.2, 0.2, 0.2, 0.5, dustOptions);
            }
        }
    }

    private boolean isInvalidEvent(@Nonnull EntityDeathEvent event) {
        final LivingEntity entity = event.getEntity();
        return EntityUtils.isTrainingDummy(entity)
            || EntityUtils.shouldIgnoreDamage(entity);
    }
}
