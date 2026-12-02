package io.github.sefiraat.slimetinker.listeners;

import io.github.sefiraat.slimetinker.events.friend.EventFriend;
import io.github.sefiraat.slimetinker.events.friend.TraitEventType;
import io.github.sefiraat.slimetinker.modifiers.Modifications;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;

import javax.annotation.Nonnull;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

import static io.github.sefiraat.slimetinker.events.friend.EventChannels.checkArmour;
import static io.github.sefiraat.slimetinker.events.friend.EventChannels.checkTool;
import static io.github.sefiraat.slimetinker.events.friend.EventChannels.settlePotionEffects;

public class PlayerDamagedListener implements Listener {

    @SuppressWarnings("unused")
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerDamaged(EntityDamageEvent event) {
        // EntityDamageByEntityEvent shares the parent's handler list. The
        // specialized callback below owns those hits, including defensive traits.
        if (event.isCancelled() || event instanceof EntityDamageByEntityEvent
            || !(event.getEntity() instanceof Player)) {
            return;
        }

        Player player = (Player) event.getEntity();
        if (!Bukkit.isOwnedByCurrentRegion(player)) return;

        EventFriend friend = new EventFriend(player, TraitEventType.PLAYER_DAMAGED);

        friend.setCause(event.getCause());
        friend.setInitialDamage(event.getDamage());

        // Properties
        checkTool(friend);
        checkArmour(friend);

        // Mods
        modChecks(event, player.getInventory().getItemInMainHand());

        // Settle
        settlePotionEffects(friend);
        event.setDamage(friend.getDamageOverride() == null ? event.getDamage() * friend.getDamageMod() : friend.getDamageOverride());
        if (friend.getDamageMod() == 0 || friend.isCancelEvent()) {
            event.setCancelled(true);
        }
    }

    @SuppressWarnings("unused")
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlayerDamagedByEntity(EntityDamageByEntityEvent event) {
        if (event.isCancelled() || !(event.getEntity() instanceof Player)) {
            return;
        }

        Player player = (Player) event.getEntity();
        if (!Bukkit.isOwnedByCurrentRegion(player)) return;

        EventFriend friend = new EventFriend(player, TraitEventType.PLAYER_DAMAGED);

        // Source-dependent defensive effects must not inspect a foreign attacker.
        if (Bukkit.isOwnedByCurrentRegion(event.getDamager())) friend.setDamagingEntity(event.getDamager());
        friend.setCause(event.getCause());
        friend.setInitialDamage(event.getDamage());

        // Properties
        checkTool(friend);
        checkArmour(friend);

        if (friend.isActionTaken()) {
            // Mods
            modChecks(event, player.getInventory().getItemInMainHand());

            // Settle
            settlePotionEffects(friend);
            event.setDamage(friend.getDamageOverride() == null ? event.getDamage() * friend.getDamageMod() : friend.getDamageOverride());
            if (friend.getDamageMod() == 0 || friend.isCancelEvent()) {
                event.setCancelled(true);
            }
        }
    }

    private void modChecks(EntityDamageEvent event, ItemStack heldItem) { // Entity Damaging player
        Map<String, Integer> modLevels = Modifications.getAllModLevels(heldItem);

        if (event instanceof EntityDamageByEntityEvent && modLevels.containsKey(Material.DIAMOND.toString())) { // DIAMOND
            modCheckDiamond((EntityDamageByEntityEvent) event, modLevels.get(Material.DIAMOND.toString()));
        }

    }

    private void modCheckDiamond(@Nonnull EntityDamageByEntityEvent event, int level) {
        if (event.getDamager() instanceof LivingEntity && Bukkit.isOwnedByCurrentRegion(event.getDamager())) {
            LivingEntity l = (LivingEntity) event.getDamager();
            int rnd = ThreadLocalRandom.current().nextInt(1, 11);
            if (rnd <= (level)) {
                Entity e = event.getDamager();
                Particle.DustOptions dustOptions = new Particle.DustOptions(Color.TEAL, 1);
                e.getWorld().spawnParticle(Particle.DUST, e.getLocation(), 50, 1.5, 1.5, 1.5, 1, dustOptions);
                l.damage(event.getDamage());
                event.setCancelled(true);
            }
        }
    }
}
