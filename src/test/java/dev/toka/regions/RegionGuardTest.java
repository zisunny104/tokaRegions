package dev.toka.regions;

import cn.nukkit.Player;
import cn.nukkit.block.BlockAir;
import cn.nukkit.entity.item.EntityArmorStand;
import cn.nukkit.event.block.BlockIgniteEvent;
import cn.nukkit.event.entity.EntityDamageByEntityEvent;
import cn.nukkit.event.entity.EntityDamageEvent;
import cn.nukkit.event.player.PlayerBucketEmptyEvent;
import cn.nukkit.event.player.PlayerBucketFillEvent;
import cn.nukkit.math.BlockFace;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/** Actions that reach past the clicked block are refused where they land. */
public class RegionGuardTest {
    /** Everything at x >= 10 is a locked region. */
    private final RegionGuard guard = new RegionGuard((player, at) -> at.x >= 10 ? "LOCKED" : null);

    private static BlockAir at(int x) {
        BlockAir block = new BlockAir();
        block.x = x;
        return block;
    }

    @Test public void bucketsStopAtTheEdge() {
        var empty = new PlayerBucketEmptyEvent(null, at(10), BlockFace.EAST, null, null, true);
        guard.onBucketEmpty(empty);
        assertTrue(empty.isCancelled());
        var fill = new PlayerBucketFillEvent(null, at(9), BlockFace.WEST, null, null);
        guard.onBucketFill(fill);
        assertTrue("the clicked source is at x=10", fill.isCancelled());
    }

    @Test public void fireAndEntitiesAreRefusedWhereTheyAre() {
        var player = mock(Player.class);
        var ignite = new BlockIgniteEvent(at(10), null, player, BlockIgniteEvent.BlockIgniteCause.FLINT_AND_STEEL);
        guard.onIgnite(ignite);
        assertTrue(ignite.isCancelled());
        var stand = mock(EntityArmorStand.class);
        stand.x = 12;
        var hit = new EntityDamageByEntityEvent(player, stand, EntityDamageEvent.DamageCause.ENTITY_ATTACK, 1f);
        guard.onHit(hit);
        assertTrue(hit.isCancelled());
    }
}
