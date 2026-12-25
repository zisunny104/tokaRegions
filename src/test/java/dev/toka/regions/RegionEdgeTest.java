package dev.toka.regions;

import cn.nukkit.block.Block;
import cn.nukkit.block.BlockAir;
import cn.nukkit.block.BlockPiston;
import cn.nukkit.block.BlockWater;
import cn.nukkit.blockentity.BlockEntityChest;
import cn.nukkit.blockentity.BlockEntityHopper;
import cn.nukkit.event.block.BlockPistonEvent;
import cn.nukkit.event.block.LiquidFlowEvent;
import cn.nukkit.event.inventory.InventoryMoveItemEvent;
import cn.nukkit.inventory.ChestInventory;
import cn.nukkit.inventory.DoubleChestInventory;
import cn.nukkit.inventory.HopperInventory;
import cn.nukkit.inventory.Inventory;
import cn.nukkit.math.BlockFace;
import dev.toka.regions.model.Region;
import dev.toka.regions.model.Region.Protection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.junit.Test;
import static org.junit.Assert.*;
import static org.mockito.Mockito.*;

/** Liquids, pistons and hoppers stop at the edge of a region that is not open. */
public class RegionEdgeTest {
    private static final Region LOCK = region(Protection.LOCK), PROTECT = region(Protection.PROTECT), OPEN = region(Protection.OPEN);

    /** x below 0: no region; 0 to 9 open; 10 to 19 locked; 20 to 29 protected; from 30 on no region. */
    private final RegionGuard guard = new RegionGuard((player, at) -> "LOCKED", at -> {
        int x = at.getFloorX();
        return Optional.ofNullable(x < 0 || x >= 30 ? null : x < 10 ? OPEN : x < 20 ? LOCK : PROTECT);
    });

    private static Region region(Protection protection) {
        Region region = mock(Region.class);
        when(region.id()).thenReturn(UUID.randomUUID());
        when(region.protection()).thenReturn(protection);
        return region;
    }

    private static <T extends Block> T at(T block, int x) {
        block.x = x;
        return block;
    }

    private static Block air(int x) { return at(new BlockAir(), x); }

    private boolean flows(int from, int to) {
        var event = new LiquidFlowEvent(air(to), at(new BlockWater(), from), 1);
        guard.onLiquidFlow(event);
        return !event.isCancelled();
    }

    private boolean moves(int piston, BlockFace facing, boolean extending, List<Block> moved, List<Block> broken) {
        var event = new BlockPistonEvent(at(new BlockPiston(), piston), facing, moved, broken, extending);
        guard.onPiston(event);
        return !event.isCancelled();
    }

    private boolean carries(Inventory from, Inventory to) {
        var event = new InventoryMoveItemEvent(from, to, null, null, InventoryMoveItemEvent.Action.SLOT_CHANGE);
        guard.onHopper(event);
        return !event.isCancelled();
    }

    private static Inventory hopper(int x) {
        var holder = mock(BlockEntityHopper.class, CALLS_REAL_METHODS);
        holder.x = x;
        var inventory = mock(HopperInventory.class);
        when(inventory.getHolder()).thenReturn(holder);
        return inventory;
    }

    private static ChestInventory chest(int x) {
        var holder = mock(BlockEntityChest.class, CALLS_REAL_METHODS);
        holder.x = x;
        var inventory = mock(ChestInventory.class);
        when(inventory.getHolder()).thenReturn(holder);
        return inventory;
    }

    private static Inventory doubleChest(int left, int right) {
        ChestInventory first = chest(left), second = chest(right);
        var inventory = mock(DoubleChestInventory.class);
        when(inventory.getLeftSide()).thenReturn(first);
        when(inventory.getRightSide()).thenReturn(second);
        return inventory;
    }

    @Test public void liquidStopsAtTheEdgeBothWays() {
        assertFalse("open into locked", flows(9, 10));
        assertFalse("locked into open", flows(10, 9));
        assertFalse("locked into protected", flows(19, 20));
        assertFalse("wilderness into protected", flows(30, 29));
    }

    @Test public void liquidFlowsInsideOneRegionAndBetweenOpenPlaces() {
        assertTrue(flows(10, 11));
        assertTrue(flows(25, 26));
        assertTrue("protection.outside is LOCK here and does not matter", flows(-5, -4));
        assertTrue("wilderness into open", flows(-1, 0));
    }

    @Test public void pistonArmAndPushedBlocksStopAtTheEdge() {
        assertFalse("the arm", moves(9, BlockFace.EAST, true, List.of(), List.of()));
        assertFalse("where the last block ends up", moves(7, BlockFace.EAST, true, List.of(air(8), air(9)), List.of()));
        assertTrue("one cell short of the edge", moves(6, BlockFace.EAST, true, List.of(air(7), air(8)), List.of()));
        assertFalse("a broken block", moves(8, BlockFace.EAST, true, List.of(), List.of(air(10))));
        assertFalse("out of a protected region", moves(28, BlockFace.EAST, true, List.of(air(29)), List.of()));
    }

    @Test public void retractingPistonsDoNotPullAcrossTheEdge() {
        assertFalse("pulled out of the locked region", moves(8, BlockFace.EAST, false, List.of(air(10)), List.of()));
        assertTrue("moves away from the edge, not over it", moves(7, BlockFace.EAST, false, List.of(air(9)), List.of()));
        assertFalse("pulled in from outside", moves(28, BlockFace.EAST, false, List.of(air(30)), List.of()));
    }

    @Test public void pistonsWorkInsideOneRegionAndInTheWilderness() {
        assertTrue(moves(12, BlockFace.EAST, true, List.of(air(13)), List.of(air(14))));
        assertTrue(moves(-9, BlockFace.WEST, true, List.of(air(-10)), List.of()));
        assertTrue(moves(-2, BlockFace.EAST, true, List.of(air(-1)), List.of()));
    }

    @Test public void hoppersNeitherTakeNorPushAcrossTheEdge() {
        assertFalse(carries(chest(10), hopper(9)));
        assertFalse(carries(hopper(9), chest(10)));
        assertTrue(carries(chest(10), hopper(11)));
        assertTrue(carries(chest(-1), hopper(0)));
        assertTrue(carries(chest(40), hopper(41)));
    }

    @Test public void bothHalvesOfADoubleChestCount() {
        assertFalse(carries(doubleChest(9, 10), hopper(9)));
        assertFalse(carries(hopper(9), doubleChest(9, 10)));
        assertTrue(carries(doubleChest(10, 11), hopper(11)));
    }

    @Test public void inventoriesWithoutAPlaceAreLeftAlone() {
        assertTrue("a pickup from the ground", carries(null, hopper(10)));
        assertTrue("no holder", carries(mock(Inventory.class), hopper(10)));
    }
}
