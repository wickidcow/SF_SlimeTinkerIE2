package io.github.sefiraat.slimetinker.utils;

import me.mrCookieSlime.Slimefun.api.BlockStorage;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** A workstation callback may mutate only its exact live, region-owned menu. */
public final class OwnedMenus {
    private OwnedMenus() {}

    public static BlockMenu current(Location point) {
        return OwnedBlocks.accessible(point) ? BlockStorage.getInventory(point) : null;
    }

    public static boolean canAccess(BlockMenu menu, Player player) {
        return Bukkit.isOwnedByCurrentRegion(player) && current(menu.getLocation()) == menu;
    }

    public static boolean insertOutput(BlockMenu menu, ItemStack output, int slot) {
        if (current(menu.getLocation()) != menu || !menu.fits(output, slot)) return false;
        ItemStack previous = menu.getItemInSlot(slot);
        ItemStack snapshot = previous == null ? null : previous.clone();
        try {
            ItemStack remainder = menu.pushItem(output.clone(), slot);
            if (remainder == null || remainder.getType().isAir() || remainder.getAmount() <= 0) return true;
            menu.replaceExistingItem(slot, snapshot);
            return false;
        } catch (RuntimeException | Error failure) {
            menu.replaceExistingItem(slot, snapshot);
            throw failure;
        }
    }
}
