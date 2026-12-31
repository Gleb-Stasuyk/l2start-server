package org.l2start.platform.hooks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.l2start.platform.api.LevelUpVitalsFilter;

/** Hook P18-LEVEL-VITALS: inert without listeners; first matching filter wins. */
class LevelUpVitalsHooksTest {
    @Test
    void stockWithoutFiltersAndOnErrors() {
        assertEquals(0, LevelUpVitalsHooks.size());
        assertFalse(CoreHooks.keepVitalsOnLevelUp(null));
        final LevelUpVitalsFilter all = p -> true;
        LevelUpVitalsHooks.add("arena", all);
        try {
            assertTrue(CoreHooks.keepVitalsOnLevelUp(null));
        } finally {
            LevelUpVitalsHooks.remove("arena", all);
        }
        assertFalse(CoreHooks.keepVitalsOnLevelUp(null));
        final LevelUpVitalsFilter boom = p -> {
            throw new IllegalStateException("boom");
        };
        LevelUpVitalsHooks.add("arena", boom);
        try {
            assertFalse(CoreHooks.keepVitalsOnLevelUp(null));
        } finally {
            LevelUpVitalsHooks.remove("arena", boom);
        }
        assertEquals(0, LevelUpVitalsHooks.size());
    }
}
