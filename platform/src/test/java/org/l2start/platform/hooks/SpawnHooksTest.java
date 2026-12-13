package org.l2start.platform.hooks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Set;

import org.junit.jupiter.api.Test;

class SpawnHooksTest {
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
}
