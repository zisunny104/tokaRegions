package dev.toka.regions.model;

import java.util.List;
import java.util.UUID;

/** The players one region lets in on their own, and the players it keeps out, as saved. */
public record AccessEntry(UUID region, List<UUID> allowed, List<UUID> restricted) {
    public AccessEntry {
        allowed = allowed == null ? List.of() : List.copyOf(allowed);
        restricted = restricted == null ? List.of() : List.copyOf(restricted);
    }

    public boolean isEmpty() { return allowed.isEmpty() && restricted.isEmpty(); }
}
