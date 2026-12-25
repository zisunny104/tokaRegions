package dev.toka.regions;

import cn.nukkit.Player;
import cn.nukkit.entity.Entity;
import cn.nukkit.entity.item.EntityArmorStand;
import cn.nukkit.entity.item.EntityBoat;
import cn.nukkit.entity.item.EntityMinecartAbstract;
import cn.nukkit.entity.item.EntityPainting;
import cn.nukkit.entity.projectile.EntityProjectile;
import cn.nukkit.event.block.BlockIgniteEvent;
import cn.nukkit.event.entity.EntityDamageByEntityEvent;
import cn.nukkit.event.player.PlayerBucketEmptyEvent;
import cn.nukkit.event.player.PlayerBucketFillEvent;
import cn.nukkit.event.player.PlayerInteractEntityEvent;
import cn.nukkit.inventory.InventoryHolder;
import cn.nukkit.math.BlockFace;
import cn.nukkit.event.EventHandler;
import cn.nukkit.event.EventPriority;
import cn.nukkit.event.Listener;
import cn.nukkit.event.block.BlockBreakEvent;
import cn.nukkit.event.block.BlockPlaceEvent;
import cn.nukkit.event.block.ItemFrameDropItemEvent;
import cn.nukkit.event.player.PlayerInteractEvent;
import cn.nukkit.level.Position;
import dev.toka.regions.link.LandLink;
import dev.toka.regions.policy.RegionAccess;

/**
 * Enforces each region's protection mode on its own, without tokaProtect. If anything goes wrong the action is allowed and
 * the error is logged at most once a minute, so a fault here can never lock players out of the world.
 */
public final class RegionGuard implements Listener {
    private final Main plugin;
    private final LandLink land;
    private long lastReport;
    private final java.util.function.BiFunction<Player, Position, String> check;
    /** What applies where no region is: the same three modes as a region has */
    private final dev.toka.regions.model.Region.Protection outside;

    public RegionGuard(Main plugin, LandLink land) {
        this.plugin = plugin;
        this.land = land;
        dev.toka.regions.model.Region.Protection parsed;
        try { parsed = dev.toka.regions.model.Region.Protection.valueOf(plugin.getConfig().getString("protection.outside", "LOCK").strip().toUpperCase(java.util.Locale.ROOT)); }
        catch (IllegalArgumentException unknown) { parsed = dev.toka.regions.model.Region.Protection.LOCK; }
        this.outside = parsed;
        this.check = this::refusal;
    }

    /** For tests: the refusal comes from the given function. */
    RegionGuard(java.util.function.BiFunction<Player, Position, String> check) {
        this.plugin = null;
        this.land = null;
        this.outside = dev.toka.regions.model.Region.Protection.LOCK;
        this.check = check;
    }

    /** Why the action is refused: null when it is allowed, LOCKED for a locked region, DENIED otherwise */
    private String refusal(Player player, Position at) {
        if (at.getLevel() == null) return null;
        try {
            String world = at.getLevel().getFolderName();
            int x = at.getFloorX(), y = at.getFloorY(), z = at.getFloorZ();
            var region = plugin.regions().at(world, x, y, z);
            if (region.isEmpty()) {
                // outside every region: what protection.outside says, but a claim of tokaLand is protected by tokaLand, so it steps aside
                if (outside == dev.toka.regions.model.Region.Protection.OPEN || Boolean.TRUE.equals(land.claimed(world, x, y, z))) return null;
                boolean admin = player.isOp() || player.hasPermission("tokaregions.admin") || player.hasPermission("toka.identity.admin");
                Boolean owns = outside == dev.toka.regions.model.Region.Protection.PROTECT && !admin ? land.ownsAny(player.getUniqueId()) : null;
                return RegionAccess.denies(outside, admin, false, owns) ? (outside == dev.toka.regions.model.Region.Protection.LOCK ? "LOCKED" : "DENIED") : null;
            }
            var found = region.get();
            var mode = found.protection();
            boolean administrator = player.isOp() || player.hasPermission("tokaregions.admin") || player.hasPermission("toka.identity.admin");
            var lists = plugin.access();
            boolean restricted = !administrator && lists.restricts(found.id(), player.getUniqueId());
            boolean listed = lists.allows(found.id(), player.getUniqueId());
            // Only ask tokaLand when the answer can matter.
            boolean protecting = mode == dev.toka.regions.model.Region.Protection.PROTECT && !administrator;
            Boolean claimed = protecting || restricted ? land.claimed(world, x, y, z) : null;
            Boolean owns = protecting && !listed && !Boolean.TRUE.equals(claimed) ? land.ownsAny(player.getUniqueId()) : null;
            return RegionAccess.denies(mode, administrator, claimed, owns, listed, restricted) ? (mode == dev.toka.regions.model.Region.Protection.LOCK ? "LOCKED" : "DENIED") : null;
        } catch (RuntimeException | LinkageError error) {
            long now = System.currentTimeMillis();
            if (now - lastReport > 60_000) {
                lastReport = now;
                plugin.warn("log.guardError", error);
            }
            return null;
        }
    }

    private boolean refuse(Player player, Position at, cn.nukkit.event.Cancellable event) {
        String why = check.apply(player, at);
        if (why == null) return false;
        event.setCancelled();
        // a locked region says nothing, as before
        if (!why.equals("LOCKED")) player.sendMessage(plugin.text(player, "guard.denied"));
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent event) {
        refuse(event.getPlayer(), event.getBlock(), event);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent event) {
        refuse(event.getPlayer(), event.getBlock(), event);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onInteract(PlayerInteractEvent event) {
        var action = event.getAction();
        if (action == PlayerInteractEvent.Action.LEFT_CLICK_BLOCK || action == PlayerInteractEvent.Action.RIGHT_CLICK_BLOCK)
            refuse(event.getPlayer(), event.getBlock(), event);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFrame(ItemFrameDropItemEvent event) {
        Position at = event.getItemFrame() != null ? event.getItemFrame() : event.getBlock();
        refuse(event.getPlayer(), at, event);
    }

    // What changes a cell other than the clicked one is asked about that cell too, so nothing crosses a region's edge.

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketEmpty(PlayerBucketEmptyEvent event) {
        refuse(event.getPlayer(), event.getBlockClicked(), event);
    }

    /** Filling takes the liquid either from the cell beside the clicked block or from the clicked block itself. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBucketFill(PlayerBucketFillEvent event) {
        Position at = event.getBlockClicked();
        if (refuse(event.getPlayer(), at, event) || event.getBlockFace() == null) return;
        BlockFace back = event.getBlockFace().getOpposite();
        refuse(event.getPlayer(), new Position(at.x + back.getXOffset(), at.y + back.getYOffset(), at.z + back.getZOffset(), at.level), event);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onIgnite(BlockIgniteEvent event) {
        if (event.getEntity() instanceof Player player) refuse(player, event.getBlock(), event);
    }

    /** Paintings, armor stands, boats and carts are part of what stands in a region. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onHit(EntityDamageByEntityEvent event) {
        Entity damager = event.getDamager();
        if (damager instanceof EntityProjectile projectile) damager = projectile.shootingEntity;
        if (damager instanceof Player player && built(event.getEntity())) refuse(player, event.getEntity(), event);
    }

    /** Taking from or dressing an entity; boarding a boat or an empty cart stays free. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onUseEntity(PlayerInteractEntityEvent event) {
        Entity entity = event.getEntity();
        if (entity instanceof EntityArmorStand || built(entity) && entity instanceof InventoryHolder) refuse(event.getPlayer(), entity, event);
    }

    private static boolean built(Entity entity) {
        return entity instanceof EntityPainting || entity instanceof EntityArmorStand || entity instanceof EntityBoat
                || entity instanceof EntityMinecartAbstract;
    }
}
