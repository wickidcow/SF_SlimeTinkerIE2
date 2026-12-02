package io.github.sefiraat.slimetinker.runnables.event;

import io.github.sefiraat.slimetinker.utils.TemporaryRecovery;
import org.bukkit.entity.Wolf;

public class RemoveWolf implements Runnable {

    private final Wolf wolf;

    public RemoveWolf(Wolf wolf) {
        this.wolf = wolf;
    }

    public void schedule(long delay) {
        // The tag survives unload/restart; entity scheduling follows the wolf between regions.
        TemporaryRecovery.expireWolf(wolf, delay);
    }

    @Override
    public void run() {
        TemporaryRecovery.recoverWolf(wolf);
    }
}
