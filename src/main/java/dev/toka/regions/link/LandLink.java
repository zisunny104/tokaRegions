package dev.toka.regions.link;

import cn.nukkit.Server;
import cn.nukkit.plugin.Plugin;
import java.lang.reflect.Method;
import java.util.UUID;

/** What tokaRegions asks tokaLand, reflectively. null always means "cannot tell" (not installed, not ready, or failed). */
public final class LandLink {
    private final Server server;

    public LandLink(Server server) { this.server = server; }

    private Method method(String name, Class<?>... parameters) {
        Plugin land = server.getPluginManager().getPlugin("tokaLand");
        if (land == null || !land.isEnabled()) return null;
        try { return Class.forName("dev.toka.land.Main", true, land.getClass().getClassLoader()).getMethod(name, parameters); }
        catch (ReflectiveOperationException | LinkageError missing) { return null; }
    }

    /** Whether any claim covers the block. */
    public Boolean claimed(String world, int x, int y, int z) {
        Method direct = method("claimedAt", String.class, int.class, int.class, int.class);
        if (direct != null) {
            try { return (Boolean) direct.invoke(null, world, x, y, z); }
            catch (ReflectiveOperationException | LinkageError failed) { return null; }
        }
        Method lookup = method("claimsAtJson", String.class, int.class, int.class, int.class);
        if (lookup == null) return null;
        try {
            String json = (String) lookup.invoke(null, world, x, y, z);
            return json == null ? null : !json.equals("[]");
        } catch (ReflectiveOperationException | LinkageError failed) { return null; }
    }

    /** The first part of every top-level claim as {world, x, y, z} of its middle; null when tokaLand cannot be asked. */
    public java.util.List<Object[]> claimCenters() {
        Method all = method("allClaims");
        if (all == null) return null;
        try {
            java.util.List<Object[]> centers = new java.util.ArrayList<>();
            for (Object claim : (java.util.Collection<?>) all.invoke(server.getPluginManager().getPlugin("tokaLand"))) {
                if (read(claim, "parentClaimId") != null) continue;
                Object part = ((java.util.List<?>) read(claim, "selections")).get(0);
                centers.add(new Object[]{read(part, "world"), middle(part, "minX", "maxX"), middle(part, "minY", "maxY"), middle(part, "minZ", "maxZ")});
            }
            return centers;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError failed) { return null; }
    }

    private static Object read(Object target, String name) throws ReflectiveOperationException { return target.getClass().getMethod(name).invoke(target); }

    private static int middle(Object part, String low, String high) throws ReflectiveOperationException {
        return (int) (((Number) read(part, low)).longValue() + ((Number) read(part, high)).longValue() >> 1);
    }

    /** Whether the player owns at least one claim. */
    public Boolean ownsAny(UUID player) {
        Method lookup = method("ownsAnyClaim", UUID.class);
        if (lookup == null) return null;
        try { return (Boolean) lookup.invoke(null, player); }
        catch (ReflectiveOperationException | LinkageError failed) { return null; }
    }
}
