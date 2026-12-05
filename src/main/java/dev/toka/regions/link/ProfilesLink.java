package dev.toka.regions.link;

import cn.nukkit.Server;
import cn.nukkit.plugin.Plugin;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** Reads and writes a player's region affiliation through tokaProfiles, reflectively so neither plugin links the other. */
public final class ProfilesLink {
    private final Server server;

    public ProfilesLink(Server server) { this.server = server; }

    private Object repository() throws ReflectiveOperationException {
        Plugin plugin = server.getPluginManager().getPlugin("tokaProfiles");
        if (plugin == null || !plugin.isEnabled()) throw new IllegalStateException("PROFILES_UNAVAILABLE");
        return plugin.getClass().getMethod("profiles").invoke(plugin);
    }

    /** The region id the player is affiliated with; empty when unset or when Profiles is not available. */
    public Optional<UUID> affiliation(UUID player) {
        try {
            Object repository = repository();
            Object found = repository.getClass().getMethod("find", UUID.class).invoke(repository, player);
            if (!(found instanceof Optional<?> profile) || profile.isEmpty()) return Optional.empty();
            String id = (String) profile.get().getClass().getMethod("affiliation").invoke(profile.get());
            return id == null || id.isEmpty() ? Optional.empty() : Optional.of(UUID.fromString(id));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return Optional.empty();
        }
    }

    // TODO: reserved for welcome-page hook-up with tokaProfiles
    /** Whether the player is new and still has to read the welcome pages (a profile made at the first login). */
    public boolean isNew(UUID player) {
        try {
            Object repository = repository();
            Object found = repository.getClass().getMethod("find", UUID.class).invoke(repository, player);
            if (!(found instanceof Optional<?> profile) || profile.isEmpty()) return false;
            Object preferences = profile.get().getClass().getMethod("preferences").invoke(profile.get());
            return preferences instanceof java.util.Map<?, ?> map && "pending".equals(map.get("welcome"));
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return false;
        }
    }

    /** Sets the affiliation, or clears it when region is null. Fails if the player has no profile. */
    @SuppressWarnings("unchecked")
    public CompletableFuture<Void> setAffiliation(UUID player, UUID region) {
        try {
            Object repository = repository();
            return (CompletableFuture<Void>) repository.getClass().getMethod("updateAffiliation", UUID.class, String.class)
                    .invoke(repository, player, region == null ? "" : region.toString());
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return CompletableFuture.failedFuture(new IllegalStateException("PROFILES_UNAVAILABLE", unavailable));
        }
    }

    /** Players whose name or alias matches; used to turn a typed name into a UUID without guessing. */
    public Set<UUID> resolveName(String name) {
        try {
            Object repository = repository();
            Object found = repository.getClass().getMethod("resolveName", String.class).invoke(repository, name);
            if (!(found instanceof Set<?> ids)) return Set.of();
            Set<UUID> result = new java.util.HashSet<>();
            ids.forEach(id -> result.add((UUID) id));
            return result;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return Set.of();
        }
    }

    /** Adds a structured line to the player's note in tokaProfiles (the record of who changed what); false when it could not be written. */
    @SuppressWarnings("unchecked")
    public CompletableFuture<Boolean> audit(UUID player, String line) {
        try {
            Plugin plugin = server.getPluginManager().getPlugin("tokaProfiles");
            if (plugin == null || !plugin.isEnabled()) return CompletableFuture.completedFuture(false);
            return (CompletableFuture<Boolean>) plugin.getClass().getMethod("appendNote", UUID.class, String.class).invoke(null, player, line);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return CompletableFuture.completedFuture(false);
        }
    }

    /** How many household changes the player made on their own, from the note entries of type "household" with by=self. */
    @SuppressWarnings("unchecked")
    public int selfChanges(UUID player) {
        try {
            Plugin plugin = server.getPluginManager().getPlugin("tokaProfiles");
            if (plugin == null || !plugin.isEnabled()) return 0;
            Object found = plugin.getClass().getMethod("noteEntries", UUID.class, String.class).invoke(null, player, "household");
            int count = 0;
            if (found instanceof java.util.List<?> list) for (Object entry : list) if (entry instanceof java.util.Map<?, ?> map && "self".equals(map.get("by"))) count++;
            return count;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return 0;
        }
    }

    /** How many players are registered in the region (read from the profiles as they are now). */
    public int population(UUID region) {
        try {
            Object repository = repository();
            Object all = repository.getClass().getMethod("snapshot").invoke(repository);
            if (!(all instanceof java.util.Map<?, ?> map)) return 0;
            int count = 0;
            String id = region.toString();
            for (Object profile : map.values()) if (id.equals(profile.getClass().getMethod("affiliation").invoke(profile))) count++;
            return count;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            return 0;
        }
    }

    /** The note line of a household change: "household from=A to=B by=self date=2026-12-05" (names without spaces). */
    public static String auditLine(String from, String to, String by) {
        return "household from=" + word(from) + " to=" + word(to) + " by=" + word(by) + " date=" + java.time.LocalDate.now();
    }

    private static String word(String text) {
        String clean = text == null ? "" : text.replaceAll("\\s+", "_").replace("#", "").replace("=", "");
        return clean.isEmpty() ? "-" : clean;
    }
}
