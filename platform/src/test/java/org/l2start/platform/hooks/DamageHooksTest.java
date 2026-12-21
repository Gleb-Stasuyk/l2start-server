package org.l2start.platform.hooks;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.l2start.platform.api.DamageFilter;

class DamageHooksTest {
    @Test
    void stockWithoutFiltersAndOnErrors() {
        assertEquals(0, DamageHooks.size());
        assertFalse(CoreHooks.blockDamage(null, null));
        final DamageFilter all = (t, a) -> true;
        DamageHooks.add("arena", all);
        try {
            assertTrue(CoreHooks.blockDamage(null, null));
        } finally {
            DamageHooks.remove("arena", all);
        }
        assertFalse(CoreHooks.blockDamage(null, null));
        final DamageFilter boom = (t, a) -> {
            throw new IllegalStateException("boom");
        };
        DamageHooks.add("arena", boom);
        try {
            assertFalse(CoreHooks.blockDamage(null, null));
        } finally {
            DamageHooks.remove("arena", boom);
        }
        assertEquals(0, DamageHooks.size());
    }
}
