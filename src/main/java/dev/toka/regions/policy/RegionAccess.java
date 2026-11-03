package dev.toka.regions.policy;

import dev.toka.regions.model.Region;

/**
 * Who may build or use blocks inside a region, from the region's protection mode alone.
 * OPEN: anyone. LOCK: nobody at all, administrators included, whatever they do and even inside a claim; switch the region to PROTECT to work in it. PROTECT: administrators, and players who already own land;
 * where a claim covers the spot, the claim's own rules decide instead and the region steps aside.
 * What tokaLand cannot tell us (not installed, or not ready) is passed as null and never counts in the player's favour.
 */
public final class RegionAccess {
    private RegionAccess() {}

    /** True when the region forbids this player here. */
    public static boolean denies(Region.Protection mode, boolean administrator, Boolean claimedHere, Boolean ownsLand) {
        return denies(mode, administrator, claimedHere, ownsLand, false, false);
    }

    /**
     * The same with the region's lists. A locked region is closed to everyone, lists or not. A restricted player is kept out of
     * the region, except where a claim covers the spot (then the claim decides, as it does for everyone). A player on the allow
     * list is let in even without land.
     */
    public static boolean denies(Region.Protection mode, boolean administrator, Boolean claimedHere, Boolean ownsLand, boolean onAllowList, boolean onRestrictList) {
        if (mode == Region.Protection.LOCK) return true;
        if (onRestrictList && !administrator && !Boolean.TRUE.equals(claimedHere)) return true;
        if (onAllowList) return false;
        return switch (mode) {
            case OPEN -> false;
            case LOCK -> true;
            case PROTECT -> {
                if (administrator) yield false;
                if (Boolean.TRUE.equals(claimedHere)) yield false;
                yield !Boolean.TRUE.equals(ownsLand);
            }
        };
    }
}
