package dev.toka.regions;

import cn.nukkit.event.EventHandler;
import cn.nukkit.event.EventPriority;
import cn.nukkit.event.Listener;
import cn.nukkit.event.block.BlockDispenseEvent;

/** Dispensers and droppers stop at a region's edge. Apart from RegionGuard because older cores lack the event. */
public final class DispenseGuard implements Listener {

    private final RegionGuard guard;

    DispenseGuard(RegionGuard guard) {
        this.guard = guard;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onDispense(BlockDispenseEvent event) {
        if (guard.crosses(event.getBlock(), event.getTarget())) event.setCancelled();
    }
}
