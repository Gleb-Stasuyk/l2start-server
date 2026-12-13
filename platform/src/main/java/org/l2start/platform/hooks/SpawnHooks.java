package org.l2start.platform.hooks;

import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hook P12-SPAWNS-STOCK-OFF (API 1.14): modules that asked to keep only module spawns ({@code data/spawns} of active modules).
 * While at least one module is in the set, {@code SpawnData.load()} skips the stock {@code data/spawns} folder. Without modules
 * (or with {@code DisableAll}) the set is empty and the stock spawns load as before.
 */
public final class SpawnHooks {
    private static final Set<String> STOCK_OFF = ConcurrentHashMap.newKeySet();

    private SpawnHooks() {
    }

    public static void stockOff(String moduleId) {
        STOCK_OFF.add(moduleId);
    }

    public static void remove(String moduleId) {
        STOCK_OFF.remove(moduleId);
    }

    /** @return true when the stock data/spawns folder must be loaded (no module turned it off) */
    public static boolean stockSpawns() {
        return STOCK_OFF.isEmpty();
    }

    /** Modules that turned the stock spawns off (for logs and //module info). */
    public static Set<String> owners() {
        return Set.copyOf(STOCK_OFF);
    }
}
