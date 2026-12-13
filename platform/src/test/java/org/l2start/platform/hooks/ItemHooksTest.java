package org.l2start.platform.hooks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.l2start.platform.api.ItemLock;
import org.l2start.platform.api.ItemUseFilter;

class ItemHooksTest {
    @Test
    void withoutModulesEverythingIsStockAndEntriesGoAwayWithTheirModule() {
        assertEquals(0, ItemHooks.size());
        assertTrue(CoreHooks.itemUse(null, null));
        assertFalse(CoreHooks.itemLocked(null));
        final ItemUseFilter deny = (p, i) -> false;
        final ItemLock lock = i -> true;
        ItemHooks.addFilter("arena", deny);
        ItemHooks.addLock("arena", lock);
        try {
            assertFalse(CoreHooks.itemUse(null, null));
            assertTrue(CoreHooks.itemLocked(null));
            ItemHooks.removeFilter("other", deny);
            assertEquals(2, ItemHooks.size());
        } finally {
            ItemHooks.removeFilter("arena", deny);
            ItemHooks.removeLock("arena", lock);
        }
        assertEquals(0, ItemHooks.size());
        assertTrue(CoreHooks.itemUse(null, null));
        assertFalse(CoreHooks.itemLocked(null));
    }

    @Test
    void aFailingEntryFallsBackToStock() {
        final ItemUseFilter boom = (p, i) -> {
            throw new IllegalStateException("boom");
        };
        final ItemLock boomLock = i -> {
            throw new IllegalStateException("boom");
        };
        ItemHooks.addFilter("arena", boom);
        ItemHooks.addLock("arena", boomLock);
        try {
            assertTrue(CoreHooks.itemUse(null, null));
            assertFalse(CoreHooks.itemLocked(null));
        } finally {
            ItemHooks.removeFilter("arena", boom);
            ItemHooks.removeLock("arena", boomLock);
        }
    }
}
