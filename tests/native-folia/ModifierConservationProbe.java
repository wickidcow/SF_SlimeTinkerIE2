package io.github.wickidcow.validation;

import io.github.sefiraat.slimetinker.items.Guide;
import io.github.sefiraat.slimetinker.items.Materials;
import io.github.sefiraat.slimetinker.items.templates.ArmourDefinition;
import io.github.sefiraat.slimetinker.items.templates.ToolDefinition;
import io.github.sefiraat.slimetinker.items.workstations.modificationstation.ModificationStation;
import io.github.sefiraat.slimetinker.modifiers.Mod;
import io.github.sefiraat.slimetinker.modifiers.Modifications;
import io.github.sefiraat.slimetinker.utils.Ids;
import io.github.sefiraat.slimetinker.utils.ItemUtils;
import io.github.sefiraat.slimetinker.utils.Keys;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItem;
import me.mrCookieSlime.Slimefun.api.BlockStorage;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;

/**
 * Runs the real modification craft body with native menus and item metadata.
 * The message-only player proxy does not certify player UI or protection behavior.
 */
public final class ModifierConservationProbe {
    private static final int ITEM_SLOT = 10;
    private static final int MODIFIER_SLOT = 12;
    private static final int OUTPUT_SLOT = 16;
    private static final String STATION_ID = "TINKERS_MOD_STATION";

    private ModifierConservationProbe() {}

    /** Creates a disposable station and verifies its craft body on its owning region. */
    public static CompletableFuture<Void> exercise(JavaPlugin probe, Location point) {
        CompletableFuture<Void> done = new CompletableFuture<>();
        Bukkit.getRegionScheduler().execute(probe, point, () -> {
            try {
                require(Bukkit.isOwnedByCurrentRegion(point), "modifier setup outside owner");
                SlimefunItem station = SlimefunItem.getById(STATION_ID);
                require(station instanceof ModificationStation, "modification station missing");
                if (!BlockStorage.hasBlockInfo(point.getBlock())) {
                    point.getBlock().setType(station.getItem().getType(), false);
                    BlockStorage.store(point.getBlock(), STATION_ID);
                }
                require(STATION_ID.equals(BlockStorage.getLocationInfo(point, "id")), "wrong fixture station");
                awaitMenu(probe, point, (ModificationStation) station, 0, done);
            } catch (Throwable failure) {
                done.completeExceptionally(failure);
            }
        });
        return done;
    }

    private static void awaitMenu(JavaPlugin probe, Location point, ModificationStation station,
                                  int attempt, CompletableFuture<Void> done) {
        Bukkit.getRegionScheduler().runDelayed(probe, point, task -> {
            try {
                require(Bukkit.isOwnedByCurrentRegion(point), "modifier verification outside owner");
                BlockMenu menu = BlockStorage.getInventory(point);
                if (menu == null) {
                    require(attempt < 40, "modification station menu unavailable");
                    awaitMenu(probe, point, station, attempt + 1, done);
                    return;
                }
                Method craft = ModificationStation.class.getDeclaredMethod("craft", BlockMenu.class, Player.class);
                craft.setAccessible(true);
                Player messagesOnly = (Player) Proxy.newProxyInstance(Player.class.getClassLoader(),
                    new Class<?>[] {Player.class}, (proxy, method, args) -> {
                        if (method.getName().equals("sendMessage")) return null;
                        if (method.getName().equals("toString")) return "ModifierConservationMessages";
                        if (method.getName().equals("hashCode")) return System.identityHashCode(proxy);
                        if (method.getName().equals("equals")) return proxy == args[0];
                        throw new UnsupportedOperationException("Unexpected player access: " + method.getName());
                    });

                verifyTool(station, menu, craft, messagesOnly);
                verifyArmour(station, menu, craft, messagesOnly);
                clear(menu);
                probe.getLogger().info("TINKER_FOLIA_MODIFIER_CONSERVATION_PASS " + point);
                done.complete(null);
            } catch (Throwable failure) {
                done.completeExceptionally(failure);
            }
        }, 10);
    }

    private static void verifyTool(ModificationStation station, BlockMenu menu, Method craft, Player player)
        throws ReflectiveOperationException {
        ItemStack tool = freshTool();
        ItemStack redstone = new ItemStack(Material.REDSTONE, 32);
        verifyBlocked(station, menu, craft, player, tool, redstone);
        craft.invoke(station, menu, player);
        ItemStack partial = requireOutput(menu, true);
        require(Modifications.getModificationMapTool(partial).get("REDSTONE") == 32,
            "tool progress does not equal consumed redstone");
        require(ItemUtils.getTinkerModifierSlots(partial) == 4, "tool modifier slot not charged exactly once");
        require(empty(menu.getItemInSlot(MODIFIER_SLOT)), "partial modifier ingredients not consumed");
        require(ItemUtils.getToolHeadMaterial(partial).equals(Ids.IRON)
            && ItemUtils.getToolBindingMaterial(partial).equals(Ids.STRING)
            && ItemUtils.getToolRodMaterial(partial).equals(Ids.IRON), "tool components changed");

        // Existing progress needs only five of the ten redstone to reach level one.
        tool = freshTool();
        var meta = tool.getItemMeta();
        var progress = Modifications.getModificationMapTool(meta.getPersistentDataContainer());
        progress.put("REDSTONE", 123);
        Modifications.setModificationMapTool(meta.getPersistentDataContainer(), progress);
        tool.setItemMeta(meta);
        verifyBlocked(station, menu, craft, player, tool, new ItemStack(Material.REDSTONE, 10));
        craft.invoke(station, menu, player);
        ItemStack leveled = requireOutput(menu, true);
        Mod redstoneMod = Modifications.getModificationDefinitionsTool().get("REDSTONE");
        require(Modifications.getModLevel(redstoneMod, leveled) == 1, "tool did not reach modifier level one");
        require(Modifications.getModificationMapTool(leveled).get("REDSTONE") == 0, "completed tool progress not reset");
        require(ItemUtils.getTinkerModifierSlots(leveled) == 5, "existing tool modifier charged another slot");
        require(menu.getItemInSlot(MODIFIER_SLOT).getAmount() == 5, "tool modifier remainder not conserved");
        verifyStackedInputRejected(station, menu, craft, player, freshTool(), new ItemStack(Material.REDSTONE, 64));
    }

    private static void verifyArmour(ModificationStation station, BlockMenu menu, Method craft, Player player)
        throws ReflectiveOperationException {
        ItemStack plates = Materials.MOD_PLATE.clone();
        plates.setAmount(3);
        verifyBlocked(station, menu, craft, player, freshArmour(), plates);
        craft.invoke(station, menu, player);
        ItemStack armour = requireOutput(menu, false);
        Mod plateMod = Modifications.getModificationDefinitionsArmour().get(Materials.MOD_PLATE.getItemId());
        require(plateMod != null && Modifications.getModLevel(plateMod, armour) == 1,
            "armour did not receive exactly one modifier level");
        require(ItemUtils.getTinkerModifierSlots(armour) == 4, "armour modifier slot not charged exactly once");
        require(menu.getItemInSlot(MODIFIER_SLOT).getAmount() == 2, "armour modifier remainder not conserved");
        require(ItemUtils.getArmourPlateMaterial(armour).equals(Ids.IRON)
            && ItemUtils.getArmourGambesonMaterial(armour).equals(Ids.LEATHER)
            && ItemUtils.getArmourLinksMaterial(armour).equals(Ids.IRON), "armour components changed");
        verifyStackedInputRejected(station, menu, craft, player, freshArmour(), plates);
    }

    private static void verifyBlocked(ModificationStation station, BlockMenu menu, Method craft, Player player,
                                      ItemStack item, ItemStack modifier) throws ReflectiveOperationException {
        clear(menu);
        menu.replaceExistingItem(ITEM_SLOT, item);
        menu.replaceExistingItem(MODIFIER_SLOT, modifier);
        menu.replaceExistingItem(OUTPUT_SLOT, new ItemStack(Material.COBBLESTONE, 64));
        byte[] beforeItem = bytes(menu.getItemInSlot(ITEM_SLOT));
        byte[] beforeModifier = bytes(menu.getItemInSlot(MODIFIER_SLOT));
        byte[] beforeOutput = bytes(menu.getItemInSlot(OUTPUT_SLOT));
        for (int attempt = 0; attempt < 3; attempt++) {
            craft.invoke(station, menu, player);
            require(Arrays.equals(beforeItem, bytes(menu.getItemInSlot(ITEM_SLOT))), "blocked craft changed input item");
            require(Arrays.equals(beforeModifier, bytes(menu.getItemInSlot(MODIFIER_SLOT))), "blocked craft changed modifier");
            require(Arrays.equals(beforeOutput, bytes(menu.getItemInSlot(OUTPUT_SLOT))), "blocked craft changed output");
        }
        menu.replaceExistingItem(OUTPUT_SLOT, null);
    }

    private static void verifyStackedInputRejected(ModificationStation station, BlockMenu menu, Method craft,
                                                  Player player, ItemStack item, ItemStack modifier)
        throws ReflectiveOperationException {
        clear(menu);
        item.setAmount(2);
        menu.replaceExistingItem(ITEM_SLOT, item);
        menu.replaceExistingItem(MODIFIER_SLOT, modifier);
        byte[] beforeItem = bytes(menu.getItemInSlot(ITEM_SLOT));
        byte[] beforeModifier = bytes(menu.getItemInSlot(MODIFIER_SLOT));
        craft.invoke(station, menu, player);
        require(Arrays.equals(beforeItem, bytes(menu.getItemInSlot(ITEM_SLOT))), "stacked input changed");
        require(Arrays.equals(beforeModifier, bytes(menu.getItemInSlot(MODIFIER_SLOT))), "stacked input consumed modifiers");
        require(empty(menu.getItemInSlot(OUTPUT_SLOT)), "stacked input duplicated output");
    }

    private static ItemStack requireOutput(BlockMenu menu, boolean tool) {
        require(empty(menu.getItemInSlot(ITEM_SLOT)), "successful craft retained input");
        ItemStack result = menu.getItemInSlot(OUTPUT_SLOT);
        require(result != null && result.getAmount() == 1, "wrong output quantity");
        require(tool ? ItemUtils.isTool(result) : ItemUtils.isArmour(result), "output lost Tinker identity");
        return result;
    }

    private static ItemStack freshTool() {
        return withSlots(Guide.PICKAXE.getStack(new ToolDefinition(
            Ids.HEAD, Ids.PICKAXE, Ids.IRON, Ids.STRING, Ids.IRON)));
    }

    private static ItemStack freshArmour() {
        return withSlots(Guide.HELM.getStack(new ArmourDefinition(
            Ids.PLATE, Ids.HELMET, Ids.IRON, Ids.LEATHER, Ids.IRON)));
    }

    private static ItemStack withSlots(ItemStack item) {
        var meta = item.getItemMeta();
        meta.getPersistentDataContainer().set(Keys.ST_MOD_SLOTS, PersistentDataType.INTEGER, 5);
        item.setItemMeta(meta);
        return item;
    }

    private static void clear(BlockMenu menu) {
        menu.replaceExistingItem(ITEM_SLOT, null);
        menu.replaceExistingItem(MODIFIER_SLOT, null);
        menu.replaceExistingItem(OUTPUT_SLOT, null);
    }

    private static boolean empty(ItemStack item) {
        return item == null || item.getType().isAir() || item.getAmount() == 0;
    }

    private static byte[] bytes(ItemStack item) {
        require(item != null, "expected fixture stack missing");
        return item.serializeAsBytes();
    }

    private static void require(boolean condition, String message) {
        if (!condition) throw new IllegalStateException(message);
    }
}
