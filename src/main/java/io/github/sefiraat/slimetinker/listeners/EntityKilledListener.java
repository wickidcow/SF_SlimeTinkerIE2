package io.github.sefiraat.slimetinker.listeners;

import io.github.sefiraat.slimetinker.events.friend.EventChannels;
import io.github.sefiraat.slimetinker.events.friend.EventFriend;
import io.github.sefiraat.slimetinker.events.friend.TraitEventType;
import io.github.sefiraat.slimetinker.modifiers.Modifications;
import io.github.sefiraat.slimetinker.utils.EntityUtils;
import io.github.sefiraat.slimetinker.utils.Experience;
import io.github.sefiraat.slimetinker.utils.ItemUtils;
import io.github.sefiraat.slimetinker.utils.OwnedParticles;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.ChestedHorse;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.inventory.ItemStack;

import javax.annotation.Nonnull;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.function.Predicate;
import java.util.Map;

import static io.github.sefiraat.slimetinker.events.friend.EventChannels.checkArmour;
import static io.github.sefiraat.slimetinker.events.friend.EventChannels.checkTool;
import static io.github.sefiraat.slimetinker.events.friend.EventChannels.settlePotionEffects;

public class EntityKilledListener implements Listener {

    @SuppressWarnings("unused")
    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerDeath(PlayerDeathEvent event) {
        if (!Bukkit.isOwnedByCurrentRegion(event.getEntity()) || event.getKeepInventory()) return;
        // Paper retains matching stacks in their original inventory slots. Transfer
        // the actual drops, not copies inserted after respawn. Removing them from
        // the drop list is mandatory to avoid duplication.
        retainProtected(event.getDrops(), event.getItemsToKeep(), ItemUtils::cannotDrop);
    }

    static <T> void retainProtected(List<T> drops, List<T> retained, Predicate<T> protectedItem) {
        Iterator<T> iterator = drops.iterator();
        while (iterator.hasNext()) {
            T item = iterator.next();
            if (protectedItem.test(item)) {
                retained.add(item);
                iterator.remove();
            }
        }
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

        int additionalStacks = appendLapisDrops(event.getDrops(), lapisLevel);
        if (additionalStacks > 0) {
            Location location = event.getEntity().getLocation().clone().add(0.5, 0.5, 0.5);
            Particle.DustOptions dustOptions = new Particle.DustOptions(Color.BLUE, 2);
            for (int i = 0; i < additionalStacks; i++) {
                OwnedParticles.spawn(Particle.DUST, location, 10, 0.2, 0.2, 0.2, 0.5, dustOptions);
            }
        }
    }

    /** Native death processing owns placement; preserve each original and its complete item metadata. */
    static int appendLapisDrops(List<ItemStack> drops, int lapisLevel) {
        List<ItemStack> additional = new ArrayList<>();
        for (ItemStack drop : drops) {
            int additionalAmount = (int) Math.floor(drop.getAmount() * (lapisLevel * 0.1));
            if (additionalAmount > 0) {
                ItemStack additionalDrop = drop.clone();
                additionalDrop.setAmount(additionalAmount);
                additional.add(additionalDrop);
            }
        }
        // Appending after iteration prevents bonus stacks from receiving another bonus.
        drops.addAll(additional);
        return additional.size();
    }

    private boolean isInvalidEvent(@Nonnull EntityDeathEvent event) {
        final LivingEntity entity = event.getEntity();
        return EntityUtils.isTrainingDummy(entity)
            || EntityUtils.shouldIgnoreDamage(entity);
    }
}
