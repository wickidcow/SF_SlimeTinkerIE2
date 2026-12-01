package io.github.sefiraat.slimetinker.runnables.event;

import io.github.sefiraat.slimetinker.SlimeTinker;
import org.bukkit.Bukkit;
import org.bukkit.entity.Wolf;

public class RemoveWolf implements Runnable {

    private final Wolf wolf;

    public RemoveWolf(Wolf wolf) {
        this.wolf = wolf;
    }

    public void schedule(long delay) {
        // Entity scheduling follows the wolf if it moves between regions.
        wolf.getScheduler().execute(SlimeTinker.getInstance(), this, null, delay);
    }

    @Override
    public void run() {
        if (!Bukkit.isOwnedByCurrentRegion(wolf)) {
            throw new IllegalStateException("Wolf removal outside owning region");
        }
        wolf.remove();
    }
}
