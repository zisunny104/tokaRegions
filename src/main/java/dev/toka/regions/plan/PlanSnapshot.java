package dev.toka.regions.plan;
import java.util.*;

/** Produced on the main thread; published atomically and read by Plan's background providers. */
public record PlanSnapshot(List<Row> regions) {
    /** claims is negative when tokaLand could not be asked. */
    public record Row(String name, long households, long claims) { }
    public PlanSnapshot { regions = List.copyOf(regions); }
}
