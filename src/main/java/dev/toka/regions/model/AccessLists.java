package dev.toka.regions.model;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Per region, the players on its allow list and on its restrict list. A player is on at most one of the two. The allow list
 * lets a player in a protected region without owning land; the restrict list keeps a player out of a region that is otherwise
 * open. Neither list changes a locked region, which stays closed to everyone. Immutable: every change returns a new value.
 */
public final class AccessLists {
    private static final AccessLists NONE = new AccessLists(Map.of());

    private final Map<UUID, AccessEntry> byRegion;

    private AccessLists(Map<UUID, AccessEntry> byRegion) { this.byRegion = byRegion; }

    public static AccessLists none() { return NONE; }

    public static AccessLists of(Collection<AccessEntry> entries) {
        Map<UUID, AccessEntry> map = new LinkedHashMap<>();
        for (AccessEntry entry : entries) if (!entry.isEmpty()) map.put(entry.region(), entry);
        return map.isEmpty() ? NONE : new AccessLists(Map.copyOf(map));
    }

    public boolean allows(UUID region, UUID player) { return allowed(region).contains(player); }

    public boolean restricts(UUID region, UUID player) { return restricted(region).contains(player); }

    public List<UUID> allowed(UUID region) { AccessEntry e = byRegion.get(region); return e == null ? List.of() : e.allowed(); }

    public List<UUID> restricted(UUID region) { AccessEntry e = byRegion.get(region); return e == null ? List.of() : e.restricted(); }

    /** The player goes on the allow list and off the restrict list. */
    public AccessLists allow(UUID region, UUID player) { return put(region, player, true); }

    /** The player goes on the restrict list and off the allow list. */
    public AccessLists restrict(UUID region, UUID player) { return put(region, player, false); }

    /** The player is on neither list. */
    public AccessLists unlist(UUID region, UUID player) {
        Set<UUID> allowed = new LinkedHashSet<>(allowed(region)), restricted = new LinkedHashSet<>(restricted(region));
        allowed.remove(player);
        restricted.remove(player);
        return with(new AccessEntry(region, new ArrayList<>(allowed), new ArrayList<>(restricted)));
    }

    /** A region that is gone takes its lists with it. */
    public AccessLists dropRegion(UUID region) {
        if (!byRegion.containsKey(region)) return this;
        Map<UUID, AccessEntry> map = new LinkedHashMap<>(byRegion);
        map.remove(region);
        return map.isEmpty() ? NONE : new AccessLists(Map.copyOf(map));
    }

    public List<AccessEntry> entries() { return List.copyOf(byRegion.values()); }

    private AccessLists put(UUID region, UUID player, boolean allow) {
        Set<UUID> allowed = new LinkedHashSet<>(allowed(region)), restricted = new LinkedHashSet<>(restricted(region));
        if (allow) { restricted.remove(player); allowed.add(player); } else { allowed.remove(player); restricted.add(player); }
        return with(new AccessEntry(region, new ArrayList<>(allowed), new ArrayList<>(restricted)));
    }

    private AccessLists with(AccessEntry entry) {
        Map<UUID, AccessEntry> map = new LinkedHashMap<>(byRegion);
        if (entry.isEmpty()) map.remove(entry.region()); else map.put(entry.region(), entry);
        return map.isEmpty() ? NONE : new AccessLists(Map.copyOf(map));
    }
}
