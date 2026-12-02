package io.github.sefiraat.slimetinker;

import java.text.MessageFormat;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

import io.github.sefiraat.slimetinker.itemgroups.ItemGroups;
import io.github.sefiraat.slimetinker.items.Casts;
import io.github.sefiraat.slimetinker.items.Dies;
import io.github.sefiraat.slimetinker.items.Guide;
import io.github.sefiraat.slimetinker.items.Materials;
import io.github.sefiraat.slimetinker.items.Mods;
import io.github.sefiraat.slimetinker.items.Parts;
import io.github.sefiraat.slimetinker.items.Workstations;
import io.github.sefiraat.slimetinker.items.tinkermaterials.TinkerMaterialManager;
import io.github.sefiraat.slimetinker.items.workstations.workbench.Workbench;
import io.github.sefiraat.slimetinker.listeners.ListenerManager;
import io.github.sefiraat.slimetinker.managers.DispatchManager;
import io.github.sefiraat.slimetinker.managers.MemoryManager;
import io.github.sefiraat.slimetinker.managers.TraitManager;
import io.github.sefiraat.slimetinker.runnables.RunnableManager;
import io.github.sefiraat.slimetinker.utils.OwnedItemPulls;
import io.github.sefiraat.slimetinker.utils.TemporaryRecovery;
import io.github.thebusybiscuit.slimefun4.api.SlimefunAddon;

import org.bstats.bukkit.Metrics;
import org.bukkit.plugin.java.JavaPlugin;

public class SlimeTinker extends JavaPlugin implements SlimefunAddon {

    public static final int RUNNABLE_TICK_RATE = 40;

    private static SlimeTinker instance;

    private final String username;
    private final String repo;

    private RunnableManager runnableManager;
    private ListenerManager listenerManager;
    private TinkerMaterialManager tinkerMaterialManager;
    private DispatchManager dispatchManager;
    private Workbench workbench;
    private TraitManager traitManager;
    private MemoryManager memoryManager;
    private Metrics metrics;

    public SlimeTinker() {
        this.username = "wickidcow";
        this.repo = "SF_SlimeTinkerIE2";
    }

    @Override
    public void onEnable() {
        metrics = new Metrics(this, 11748);

        instance = this;
        TemporaryRecovery.start(this);

        getLogger().info("########################################");
        getLogger().info("             SlimeTinker2              ");
        getLogger().info(" Original by Sefiraat - IE2/Gugu fork ");
        getLogger().info("########################################");
        getLogger().info("✦ 🛠 Loading SlimeTinker IE2... ✦ | Maintained by wickidcow | Report issues: "
            + getBugTrackerURL());

        ItemGroups.set(this);
        Materials.set(this);
        Dies.set(this);
        Casts.set(this);
        Parts.set(this);
        Guide.set(this);
        Mods.set(this);
        Workstations.set(this);

        traitManager = new TraitManager();
        tinkerMaterialManager = new TinkerMaterialManager();
        dispatchManager = new DispatchManager();
        memoryManager = new MemoryManager();

        this.listenerManager = new ListenerManager(this, this.getServer().getPluginManager());
        runnableManager = new RunnableManager();
    }

    @Override
    public void onDisable() {
        OwnedItemPulls.shutdown();
        TemporaryRecovery.stop();
        if (metrics != null) {
            metrics.shutdown();
        }
        if (runnableManager != null) {
            runnableManager.stop();
        }
        saveConfig();
        instance = null;
    }

    public RunnableManager getRunnableManager() {
        return runnableManager;
    }

    public ListenerManager getListenerManager() {
        return listenerManager;
    }

    public TinkerMaterialManager getCmManager() {
        return tinkerMaterialManager;
    }

    public DispatchManager getDispatchManager() {
        return dispatchManager;
    }

    public Workbench getWorkbench() {
        return workbench;
    }

    public void setWorkbench(Workbench workbench) {
        this.workbench = workbench;
    }

    public TraitManager getTraitManager() {
        return traitManager;
    }

    @Nonnull
    @Override
    public JavaPlugin getJavaPlugin() {
        return this;
    }

    @Nullable
    @Override
    public String getBugTrackerURL() {
        return MessageFormat.format("https://github.com/{0}/{1}/issues/", this.username, this.repo);
    }

    public static SlimeTinker getInstance() {
        return instance;
    }
}
