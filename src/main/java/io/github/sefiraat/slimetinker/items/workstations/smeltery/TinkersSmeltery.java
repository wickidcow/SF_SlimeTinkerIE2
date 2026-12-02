package io.github.sefiraat.slimetinker.items.workstations.smeltery;

import io.github.mooy1.infinitylib.machines.TickingMenuBlock;
import io.github.sefiraat.slimetinker.items.Materials;
import io.github.sefiraat.slimetinker.SlimeTinker;
import io.github.sefiraat.slimetinker.utils.OwnedBlocks;
import io.github.sefiraat.slimetinker.utils.OwnedMenus;
import io.github.sefiraat.slimetinker.utils.GUIItems;
import io.github.sefiraat.slimetinker.utils.ThemeUtils;
import io.github.thebusybiscuit.slimefun4.api.items.ItemGroup;
import io.github.thebusybiscuit.slimefun4.api.items.SlimefunItemStack;
import io.github.thebusybiscuit.slimefun4.api.recipes.RecipeType;
import io.github.thebusybiscuit.slimefun4.utils.ChestMenuUtils;
import me.mrCookieSlime.CSCoreLibPlugin.Configuration.Config;
import me.mrCookieSlime.Slimefun.api.BlockStorage;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenu;
import me.mrCookieSlime.Slimefun.api.inventory.BlockMenuPreset;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.inventory.ItemStack;

import javax.annotation.Nonnull;
import java.util.HashMap;
import java.util.Map;
import java.util.LinkedHashMap;
import java.util.concurrent.ConcurrentHashMap;

public class TinkersSmeltery extends TickingMenuBlock {

    protected static final int[] CAST_STORE_SLOTS = {36, 37, 38, 39, 40, 41, 42, 43, 44, 45, 46, 47, 48, 49, 50, 51, 52, 53};
    protected static final int INPUT_SLOT = 10;
    protected static final int CAST_SLOT = 13;
    protected static final int OUTPUT_SLOT = 16;
    protected static final int PURGE_BUTTON = 32;
    protected static final int ALLOY_BUTTON = 33;
    protected static final int POUR_BUTTON = 34;
    protected static final int LAVA_INFO = 28;
    protected static final int METAL_INFO = 30;
    private static final int[] BACKGROUND_SLOTS = {27, 29, 31, 35};
    private static final int[] BACKGROUND_INPUT_SLOTS = {0, 1, 2, 9, 11, 18, 19, 20};
    private static final int[] BACKGROUND_CAST_SLOTS = {3, 4, 5, 12, 14, 21, 22, 23};
    private static final int[] BACKGROUND_OUTPUT_SLOTS = {6, 7, 8, 15, 17, 24, 25, 26};
    private final Map<Location, TinkersSmelteryCache> caches = new ConcurrentHashMap<>();

    public TinkersSmeltery(ItemGroup itemGroup, SlimefunItemStack item, RecipeType recipeType, ItemStack[] recipe) {
        super(itemGroup, item, recipeType, recipe);
    }

    @Override
    protected void tick(Block block, BlockMenu blockMenu) {
        Location location = block.getLocation();
        if (!OwnedBlocks.accessible(location)) return;
        if (BlockStorage.getInventory(location) != blockMenu) return;
        TinkersSmelteryCache cache = initialize(blockMenu, location);
        cache.process(false);
    }

    @Override
    protected void setup(BlockMenuPreset blockMenuPreset) {

        blockMenuPreset.setSize(54);

        blockMenuPreset.drawBackground(ChestMenuUtils.getBackground(), BACKGROUND_SLOTS);
        blockMenuPreset.drawBackground(GUIItems.MENU_BACKGROUND_INPUT, BACKGROUND_INPUT_SLOTS);
        blockMenuPreset.drawBackground(GUIItems.MENU_BACKGROUND_OUTPUT, BACKGROUND_OUTPUT_SLOTS);
        blockMenuPreset.drawBackground(GUIItems.MENU_BACKGROUND_CAST, BACKGROUND_CAST_SLOTS);

        blockMenuPreset.addItem(LAVA_INFO, GUIItems.menuLavaInfo(0, 0, TinkersSmelteryCache.LAVA_MAX));
        blockMenuPreset.addItem(METAL_INFO, GUIItems.menuMetalInfo(0, 0, TinkersSmelteryCache.METALS_MAX, null));

        blockMenuPreset.addItem(PURGE_BUTTON, GUIItems.MENU_PURGE);
        blockMenuPreset.addMenuClickHandler(PURGE_BUTTON, (player, i, itemStack, clickAction) -> false);

        blockMenuPreset.addItem(ALLOY_BUTTON, GUIItems.MENU_ALLOY);
        blockMenuPreset.addMenuClickHandler(ALLOY_BUTTON, (player, i, itemStack, clickAction) -> false);

        blockMenuPreset.addItem(POUR_BUTTON, GUIItems.MENU_POUR);
        blockMenuPreset.addMenuClickHandler(POUR_BUTTON, (player, i, itemStack, clickAction) -> false);

    }

    @Override
    protected int[] getInputSlots() {
        return new int[]{INPUT_SLOT};
    }

    @Override
    protected int[] getOutputSlots() {
        return new int[]{OUTPUT_SLOT};
    }

    @Override
    protected void onBreak(@Nonnull BlockBreakEvent event, @Nonnull BlockMenu blockMenu) {
        super.onBreak(event, blockMenu);
        Location location = blockMenu.getLocation();
        TinkersSmelteryCache simpleInventoryCache = caches.remove(location);
        if (simpleInventoryCache != null) {
            simpleInventoryCache.kill(location);
        }
        blockMenu.dropItems(location, INPUT_SLOT);
        blockMenu.dropItems(location, CAST_STORE_SLOTS);
    }

    @Override
    protected void onNewInstance(@Nonnull BlockMenu menu, @Nonnull Block b) {
        super.onNewInstance(menu, b);
        Location location = b.getLocation();
        if (OwnedBlocks.accessible(location)) {
            initialize(menu, location);
        } else {
            // Core may instantiate menus before a region owns them. Never process
            // input from that callback; validate the exact menu on its owner.
            SlimeTinker plugin = SlimeTinker.getInstance();
            Bukkit.getRegionScheduler().execute(plugin, location, () -> {
                if (plugin.isEnabled() && OwnedBlocks.accessible(location)
                    && BlockStorage.getInventory(location) == menu) {
                    initialize(menu, location);
                }
            });
        }
    }

    private TinkersSmelteryCache initialize(BlockMenu menu, Location location) {
        if (!OwnedBlocks.accessible(location)) throw new IllegalStateException("Smeltery cache outside owner");
        TinkersSmelteryCache previous = caches.get(location);
        if (previous != null && previous.belongsTo(menu)) return previous;

        // Decode the complete saved tank before installing handlers or consuming input.
        String lava = BlockStorage.getLocationInfo(location, TinkersSmelteryCache.LAVA_LEVEL_BS);
        Config c = BlockStorage.getLocationInfo(location);
        Map<String, String> stored = new LinkedHashMap<>();
        for (String key : c.getKeys()) {
            if (key.startsWith(TinkersSmelteryCache.METAL_LEVEL_PREFIX)) stored.put(key, c.getString(key));
        }
        TinkersSmelteryCache.SavedTank saved = TinkersSmelteryCache.decode(lava, stored);
        TinkersSmelteryCache cache = new TinkersSmelteryCache(menu, saved);
        caches.put(location, cache);
        menu.addMenuOpeningHandler(player -> validateMultiblock(menu, player));
        return cache;
    }

    private void validateMultiblock(BlockMenu blockMenu, Player player) {

        // This is garbage - need something better in future - needs to be modular like the real smeltery
        Map<String, Integer> blockMapMaster = new HashMap<>();

        blockMapMaster.put(Materials.SEARED_BRICK_BLOCK.getItemId(), 6);
        blockMapMaster.put(Materials.SEARED_TANK.getItemId(), 1);
        blockMapMaster.put(Materials.SPOUT.getItemId(), 1);
        blockMapMaster.put(Materials.SMELTERY_CONTROLLER.getItemId(), 1);

        Location controllerLoc = blockMenu.getLocation();
        if (!Bukkit.isOwnedByCurrentRegion(player)) return;
        if (!OwnedMenus.canAccess(blockMenu, player)) {
            player.sendMessage(ThemeUtils.WARNING + "The smeltery must be in your current region.");
            player.closeInventory();
            return;
        }
        Map<String, Integer> blockMapXY = getBlockMap(controllerLoc, true);
        Map<String, Integer> blockMapZY = getBlockMap(controllerLoc, false);

        if (!blockMapXY.equals(blockMapMaster) && !blockMapZY.equals(blockMapMaster)) {
            player.sendMessage(ThemeUtils.WARNING + "This multiblock has not been setup correctly.");
            player.closeInventory();
        }

    }

    private Map<String, Integer> getBlockMap(Location center, boolean spanX) {
        Map<String, Integer> counts = new HashMap<>();
        for (int lateral = -1; lateral <= 1; lateral++) {
            for (int y = -1; y <= 1; y++) {
                Location point = center.clone().add(spanX ? lateral : 0, y, spanX ? 0 : lateral);
                if (!OwnedBlocks.accessible(point)) return Map.of();
                String id = BlockStorage.getLocationInfo(point, "id");
                if (id != null) counts.merge(id, 1, Integer::sum);
            }
        }
        return counts;
    }
}
