package org.l2start.platform.hooks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

class SpawnHooksTest {
    @AfterEach
    void clear() {
        SpawnHooks.clear();
    }

    @Test
    void stockSpawnsStayOnWithoutModulesAndComeBackWhenTheOwnerIsRemoved() {
        assertTrue(SpawnHooks.stockSpawns());
        assertTrue(CoreHooks.stockSpawns());
        SpawnHooks.stockOff("arena");
        try {
            assertFalse(SpawnHooks.stockSpawns());
            assertFalse(CoreHooks.stockSpawns());
            assertEquals(Set.of("arena"), SpawnHooks.owners());
            SpawnHooks.remove("other");
            assertFalse(SpawnHooks.stockSpawns());
        } finally {
            SpawnHooks.remove("arena");
        }
        assertTrue(SpawnHooks.stockSpawns());
        assertTrue(CoreHooks.stockSpawns());
    }

    @Test
    void allowlistIsIgnoredWhileStockIsOnAndAppliedWhileStockIsOff() {
        SpawnHooks.allow("arena", List.of("Giran/GiranNPCs.xml", "Aden/AdenNPCs.xml"));
        assertTrue(SpawnHooks.stockSpawns());
        assertTrue(SpawnHooks.allowedPaths().isEmpty());
        assertTrue(CoreHooks.stockSpawnAllow().isEmpty());

        SpawnHooks.stockOff("arena");
        assertEquals(List.of("Giran/GiranNPCs.xml", "Aden/AdenNPCs.xml"), SpawnHooks.allowedPaths());
        assertEquals(List.of("Giran/GiranNPCs.xml", "Aden/AdenNPCs.xml"), CoreHooks.stockSpawnAllow());

        SpawnHooks.remove("arena");
        assertTrue(SpawnHooks.stockSpawns());
        assertTrue(SpawnHooks.allowedPaths().isEmpty());
    }

    @Test
    void sanitizeRejectsTraversalAndKeepsRelativeSpawnPaths() {
        assertEquals("Giran/GiranNPCs.xml", SpawnHooks.sanitize(" Giran\\GiranNPCs.xml "));
        assertEquals("Giran/GiranNPCs.xml", SpawnHooks.sanitize("data/spawns/Giran/GiranNPCs.xml"));
        assertEquals("Giran/GiranNPCs.xml", SpawnHooks.sanitize("./Giran/GiranNPCs.xml"));
        assertNull(SpawnHooks.sanitize(null));
        assertNull(SpawnHooks.sanitize(""));
        assertNull(SpawnHooks.sanitize("../Giran/GiranNPCs.xml"));
        assertNull(SpawnHooks.sanitize("/Giran/GiranNPCs.xml"));
        assertNull(SpawnHooks.sanitize("Giran/../Aden/x.xml"));
    }
}
