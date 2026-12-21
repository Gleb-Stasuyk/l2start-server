package org.l2start.platform.hooks;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Hook P12-SPAWNS-STOCK-OFF (API 1.14+): modules that asked to keep only module spawns ({@code data/spawns} of active modules),
 * optionally with an allowlist of relative stock spawn paths (API 1.21). While at least one module is in the off-set,
 * {@code SpawnData.load()} skips the full stock {@code data/spawns} folder and instead loads only the union of allowed
 * relative paths (if any). Without modules (or with {@code DisableAll}) the set is empty and the stock spawns load as before.
 */
public final class SpawnHooks {
    private static final Set<String> STOCK_OFF = ConcurrentHashMap.newKeySet();
    private static final Map<String, Set<String>> STOCK_ALLOW = new ConcurrentHashMap<>();

    private SpawnHooks() {
    }

    public static void stockOff(String moduleId) {
        STOCK_OFF.add(moduleId);
    }

    /** Relative paths under {@code data/spawns} (e.g. {@code Giran/GiranNPCs.xml}) still loaded while stock is off. */
    public static void allow(String moduleId, Collection<String> relativePaths) {
        final Set<String> clean = new LinkedHashSet<>();
        if (relativePaths != null) {
            for (String raw : relativePaths) {
                final String path = sanitize(raw);
                if (path != null) {
                    clean.add(path);
                }
            }
        }
        if (clean.isEmpty()) {
            STOCK_ALLOW.remove(moduleId);
        } else {
            STOCK_ALLOW.put(moduleId, clean);
        }
    }

    public static void remove(String moduleId) {
        STOCK_OFF.remove(moduleId);
        STOCK_ALLOW.remove(moduleId);
    }

    /** @return true when the full stock data/spawns folder must be loaded (no module turned it off) */
    public static boolean stockSpawns() {
        return STOCK_OFF.isEmpty();
    }

    /**
     * Relative paths under {@code data/spawns} to load while stock is off. Empty when stock is fully on, or when nobody
     * asked for an allowlist.
     */
    public static List<String> allowedPaths() {
        if (STOCK_OFF.isEmpty()) {
            return List.of();
        }
        final LinkedHashSet<String> out = new LinkedHashSet<>();
        for (Set<String> paths : STOCK_ALLOW.values()) {
            out.addAll(paths);
        }
        return List.copyOf(out);
    }

    /** Modules that turned the stock spawns off (for logs and //module info). */
    public static Set<String> owners() {
        return Set.copyOf(STOCK_OFF);
    }

    /**
     * Trim, unify separators, reject empty / absolute / {@code ..} paths. Null when the entry is unusable.
     */
    public static String sanitize(String raw) {
        if (raw == null) {
            return null;
        }
        String path = raw.trim().replace('\\', '/');
        while (path.startsWith("./")) {
            path = path.substring(2);
        }
        if (path.isEmpty() || path.startsWith("/") || path.contains("..")) {
            return null;
        }
        // Drop a redundant data/spawns/ prefix if a module passed a datapack-style path.
        final String lower = path.toLowerCase(Locale.ROOT);
        if (lower.startsWith("data/spawns/")) {
            path = path.substring("data/spawns/".length());
        }
        return path.isEmpty() ? null : path;
    }

    /** For tests: clear every registration. */
    static void clear() {
        STOCK_OFF.clear();
        STOCK_ALLOW.clear();
    }
}
