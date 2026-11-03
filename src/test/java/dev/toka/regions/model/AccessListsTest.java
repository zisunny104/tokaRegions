package dev.toka.regions.model;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.UUID;
import org.junit.Test;

public class AccessListsTest {
    private static final UUID REGION = UUID.randomUUID(), ALEX = UUID.randomUUID(), SAM = UUID.randomUUID();

    @Test public void aPlayerIsOnOneListAtATime() {
        var lists = AccessLists.none().allow(REGION, ALEX).restrict(REGION, ALEX);
        assertFalse(lists.allows(REGION, ALEX));
        assertTrue(lists.restricts(REGION, ALEX));
        lists = lists.allow(REGION, ALEX);
        assertTrue(lists.allows(REGION, ALEX));
        assertFalse(lists.restricts(REGION, ALEX));
    }

    @Test public void unlistRemovesFromBothAndAnEmptyRegionLeavesNoEntry() {
        var lists = AccessLists.none().allow(REGION, ALEX).restrict(REGION, SAM).unlist(REGION, ALEX).unlist(REGION, SAM);
        assertTrue(lists.entries().isEmpty());
    }

    @Test public void droppingARegionTakesItsListsAndKeepsTheOthers() {
        UUID other = UUID.randomUUID();
        var lists = AccessLists.none().allow(REGION, ALEX).allow(other, SAM).dropRegion(REGION);
        assertEquals(1, lists.entries().size());
        assertTrue(lists.allows(other, SAM));
    }

    @Test public void anotherRegionIsNotAffected() {
        assertFalse(AccessLists.none().allow(REGION, ALEX).allows(UUID.randomUUID(), ALEX));
    }
}
