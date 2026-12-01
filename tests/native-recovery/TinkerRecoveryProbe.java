package recovery;

import io.github.sefiraat.slimetinker.items.Guide;
import io.github.sefiraat.slimetinker.items.templates.ToolDefinition;
import io.github.sefiraat.slimetinker.items.templates.ArmourDefinition;
import io.github.sefiraat.slimetinker.modifiers.Modifications;
import io.github.sefiraat.slimetinker.utils.Ids;
import io.github.sefiraat.slimetinker.utils.ItemUtils;
import io.github.sefiraat.slimetinker.utils.Keys;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.Chest;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

public final class TinkerRecoveryProbe extends JavaPlugin {
    private static final int SLOT = 4;
    private static final int ARMOUR_SLOT = 13;

    private static void require(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof ConsoleCommandSender) || args.length != 1) {
            return false;
        }
        String stage = args[0];
        if (!stage.equals("seed") && !stage.equals("candidate") && !stage.equals("replay")) {
            return false;
        }
        Path dir = getDataFolder().toPath();
        try {
            Files.createDirectories(dir);
            World world = Bukkit.getWorlds().get(0);
            Block block = world.getBlockAt(0, 100, 0);
            if (stage.equals("seed")) {
                require(!Files.exists(dir.resolve("tool.bin")), "Seed already exists");
                require(Bukkit.getPluginManager().getPlugin("SlimeTinker").getDescription().getVersion().equals("2.0.7"), "Wrong seed addon");
                ItemStack tool = Guide.PICKAXE.getStack(new ToolDefinition(
                    Ids.HEAD, Ids.PICKAXE, Ids.IRON, Ids.STRING, Ids.IRON));
                ItemMeta meta = tool.getItemMeta();
                var data = meta.getPersistentDataContainer();
                data.set(Keys.ST_EXP_CURRENT, PersistentDataType.INTEGER, 37);
                data.set(Keys.ST_EXP_REQUIRED, PersistentDataType.DOUBLE, 169.0);
                data.set(Keys.ST_LEVEL, PersistentDataType.INTEGER, 2);
                data.set(Keys.ST_MOD_SLOTS, PersistentDataType.INTEGER, 1);
                Map<String, Integer> progress = new LinkedHashMap<>();
                for (String modifier : Modifications.getModificationListTool()) {
                    progress.put(modifier, 0);
                }
                require(progress.containsKey("REDSTONE"), "Missing historical redstone modifier");
                progress.put("REDSTONE", 3);
                Modifications.setModificationMapTool(data, progress);
                tool.setItemMeta(meta);
                ItemUtils.rebuildTinkerLore(tool);
                checkTool(tool);
                block.setType(Material.CHEST);
                Chest chest = (Chest) block.getState();
                chest.getBlockInventory().setItem(SLOT, tool);
                require(chest.getBlockInventory().getItem(SLOT).equals(tool), "Seed chest mismatch");
                Files.write(dir.resolve("tool.bin"), tool.serializeAsBytes());

                ItemStack armour = Guide.HELM.getStack(new ArmourDefinition(
                    Ids.PLATE, Ids.HELMET, Ids.IRON, Ids.LEATHER, Ids.IRON));
                ItemMeta armourMeta = armour.getItemMeta();
                var armourData = armourMeta.getPersistentDataContainer();
                armourData.set(Keys.ST_EXP_CURRENT, PersistentDataType.INTEGER, 53);
                armourData.set(Keys.ST_EXP_REQUIRED, PersistentDataType.DOUBLE, 219.7);
                armourData.set(Keys.ST_LEVEL, PersistentDataType.INTEGER, 3);
                armourData.set(Keys.ST_MOD_SLOTS, PersistentDataType.INTEGER, 2);
                Map<String, Integer> armourProgress = new LinkedHashMap<>();
                for (String modifier : Modifications.getModificationListArmour()) {
                    armourProgress.put(modifier, 5);
                }
                require(!armourProgress.isEmpty(), "Missing historical armour modifiers");
                Modifications.setModificationMapArmour(armourData, armourProgress);
                armour.setItemMeta(armourMeta);
                ItemUtils.damageTinkersItem(armour, armour.getType().getMaxDurability());
                ItemUtils.rebuildTinkerLore(armour);
                checkArmour(armour);
                require(ItemUtils.isTinkersBroken(armour), "Historical armour must be broken");
                chest.getBlockInventory().setItem(ARMOUR_SLOT, armour);
                require(armour.equals(chest.getBlockInventory().getItem(ARMOUR_SLOT)), "Seed armour mismatch");
                Files.write(dir.resolve("armour.bin"), armour.serializeAsBytes());
                world.save();
            } else {
                require(Bukkit.getPluginManager().getPlugin("SlimeTinker").getDescription().getVersion().equals("2.0.8"), "Wrong candidate addon");
                require(block.getState() instanceof Chest, "Historical chest missing");
                Chest chest = (Chest) block.getState();
                ItemStack original = ItemStack.deserializeBytes(Files.readAllBytes(dir.resolve("tool.bin")));
                ItemStack persisted = chest.getBlockInventory().getItem(SLOT);
                require(persisted != null && persisted.equals(original), "Historical chest tool changed");
                checkTool(persisted);
                ItemStack copy = persisted.clone();
                ItemUtils.rebuildTinkerLore(copy);
                checkTool(copy);
                require(copy.getItemMeta().getPersistentDataContainer().equals(
                    original.getItemMeta().getPersistentDataContainer()), "Presentation refresh changed historical PDC");
                require(copy.getType() == original.getType() && copy.getAmount() == original.getAmount(), "Presentation refresh changed identity or quantity");
                require(chest.getBlockInventory().getItem(SLOT).equals(original), "Read-only probe changed original");

                ItemStack oldArmour = ItemStack.deserializeBytes(Files.readAllBytes(dir.resolve("armour.bin")));
                ItemStack savedArmour = chest.getBlockInventory().getItem(ARMOUR_SLOT);
                require(savedArmour != null && savedArmour.equals(oldArmour), "Historical chest armour changed");
                checkArmour(savedArmour);
                require(ItemUtils.isTinkersBroken(savedArmour), "Broken state was lost");
                ItemStack repaired = savedArmour.clone();
                ItemUtils.rebuildTinkerLore(repaired);
                require(repaired.equals(savedArmour) || samePersistentData(repaired, savedArmour),
                    "Armour presentation refresh changed persistent data");
                ItemUtils.repairItem(repaired, 7);
                require(((Damageable) repaired.getItemMeta()).getDamage() ==
                    ((Damageable) oldArmour.getItemMeta()).getDamage() - 7, "Partial repair changed unexpected durability");
                checkArmour(repaired);
                ItemUtils.repairItem(repaired);
                checkArmour(repaired);
                require(((Damageable) repaired.getItemMeta()).getDamage() == 0, "Full repair failed");
                require(samePersistentData(repaired, oldArmour), "Repair changed historical armour metadata");
                require(chest.getBlockInventory().getItem(ARMOUR_SLOT).equals(oldArmour), "Clone repair changed original armour");
                int occupied = 0;
                for (ItemStack item : chest.getBlockInventory().getContents()) {
                    if (item != null && !item.getType().isAir()) {
                        occupied++;
                    }
                }
                require(occupied == 2, "Historical chest gained or lost an item");
            }
            Files.writeString(dir.resolve(stage + ".pass"), "PASS\n");
            getLogger().info("TINKER_RECOVERY_" + stage.toUpperCase(java.util.Locale.ROOT) + "_PASS");
        } catch (Exception | AssertionError ex) {
            getLogger().log(java.util.logging.Level.SEVERE, "Tinker recovery failed: " + stage, ex);
            try {
                Files.writeString(dir.resolve(stage + ".fail"), ex.toString());
            } catch (Exception ignored) {
                // Missing pass marker also fails the harness.
            }
        }
        return true;
    }

    private static boolean samePersistentData(ItemStack a, ItemStack b) {
        return a.getType() == b.getType() && a.getAmount() == b.getAmount()
            && a.getItemMeta().getPersistentDataContainer().equals(b.getItemMeta().getPersistentDataContainer());
    }

    private static void checkArmour(ItemStack item) {
        require(item.getType() == Material.LEATHER_HELMET && item.getAmount() == 1, "Armour identity or quantity changed");
        require(ItemUtils.isArmour(item), "Armour identity unreadable");
        require(Ids.IRON.equals(ItemUtils.getArmourPlateMaterial(item)), "Plate changed");
        require(Ids.LEATHER.equals(ItemUtils.getArmourGambesonMaterial(item)), "Gambeson changed");
        require(Ids.IRON.equals(ItemUtils.getArmourLinksMaterial(item)), "Links changed");
        require(ItemUtils.getTinkerExp(item) == 53 && ItemUtils.getTinkerLevel(item) == 3
            && ItemUtils.getTinkerModifierSlots(item) == 2, "Armour progress changed");
        require(Double.valueOf(219.7).equals(item.getItemMeta().getPersistentDataContainer()
            .get(Keys.ST_EXP_REQUIRED, PersistentDataType.DOUBLE)), "Exact armour required experience changed");
        Map<String, Integer> progress = Modifications.getModificationMapArmour(item);
        require(!progress.isEmpty() && progress.values().stream().allMatch(value -> value == 5),
            "Armour modifier progress changed");
    }

    private static void checkTool(ItemStack item) {
        require(item.getAmount() == 1 && item.getType() == Material.STONE_PICKAXE, "Unexpected tool material or amount");
        require(ItemUtils.isTool(item), "Historical tool identity unreadable");
        require(Ids.IRON.equals(ItemUtils.getToolHeadMaterial(item)), "Head material changed");
        require(Ids.STRING.equals(ItemUtils.getToolBindingMaterial(item)), "Binding material changed");
        require(Ids.IRON.equals(ItemUtils.getToolRodMaterial(item)), "Rod material changed");
        require(ItemUtils.getTinkerExp(item) == 37 && ItemUtils.getTinkerLevel(item) == 2
            && ItemUtils.getTinkerRequiredExp(item) == 169 && ItemUtils.getTinkerModifierSlots(item) == 1, "Progress or slots changed");
        require(Integer.valueOf(3).equals(Modifications.getModificationMapTool(item).get("REDSTONE")), "Modifier progress changed");
    }
}
