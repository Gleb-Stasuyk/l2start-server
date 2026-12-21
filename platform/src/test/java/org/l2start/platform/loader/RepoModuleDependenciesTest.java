package org.l2start.platform.loader;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.l2start.platform.Platform;
import org.l2start.platform.loader.ModuleManifest.Dependency;

/**
 * The real modules of the repository (modules/*&#47;module.json): every manifest is valid, every dependency (required or
 * optional) names an existing module whose version satisfies the range, and the dependency resolver refuses nothing for the
 * module sets of the Sieghardt profiles (solo, online: module.json defaults) and of the Arena server (modules.local.ini).
 * Before this check, bots-core 0.8.0 with bots-brain-basic still asking for ^0.7 passed ant test and aborted the Arena start.
 */
class RepoModuleDependenciesTest {
    private static final Path MODULES = Path.of("modules");

    private static Map<String, ModuleManifest> readAll() throws IOException {
        final Map<String, ModuleManifest> all = new TreeMap<>();
        final List<String> invalid = new ArrayList<>();
        try (Stream<Path> dirs = Files.list(MODULES)) {
            for (Path d : dirs.filter(Files::isDirectory).sorted().toList()) {
                if (!Files.isRegularFile(d.resolve(ManifestReader.FILE)) || d.getFileName().toString().startsWith("_")) {
                    continue;
                }
                try {
                    final ModuleManifest m = ManifestReader.read(d);
                    all.put(m.id(), m);
                } catch (ManifestException e) {
                    invalid.add(d.getFileName() + ": " + e.getMessage());
                }
            }
        }
        assertTrue(invalid.isEmpty(), "invalid manifests: " + invalid);
        assertTrue(all.size() >= 10, "modules found: " + all.keySet());
        return all;
    }

    private static List<String> dependencyProblems(Map<String, ModuleManifest> mods) {
        final List<String> bad = new ArrayList<>();
        for (ModuleManifest m : mods.values()) {
            for (Dependency d : m.dependencies()) {
                final ModuleManifest dep = mods.get(d.id());
                if (dep == null) {
                    bad.add(m.id() + ": dependency " + d.id() + " is not a module");
                } else if (!d.range().matches(dep.version())) {
                    bad.add(m.id() + ": " + (d.optional() ? "optional " : "") + "dependency " + d.id() + " " + dep.version() + " does not match " + d.version());
                }
            }
        }
        return bad;
    }

    /** Result of the resolver for the enabled subset, as the bootstrap does it. */
    private static DependencyResolver.Result resolve(Map<String, ModuleManifest> all, Set<String> enabled) {
        final List<ModuleManifest> on = new ArrayList<>();
        final Set<String> off = new HashSet<>();
        for (ModuleManifest m : all.values()) {
            if (enabled.contains(m.id())) {
                on.add(m);
            } else {
                off.add(m.id());
            }
        }
        return DependencyResolver.resolve(on, off, Platform.API_VERSION, Map.of());
    }

    private static Set<String> defaults(Map<String, ModuleManifest> all, String profile) {
        final Set<String> on = new HashSet<>();
        for (ModuleManifest m : all.values()) {
            if (m.defaultEnabled(profile)) {
                on.add(m.id());
            }
        }
        return on;
    }

    @Test
    void everyManifestIsValidAndEveryDependencyRangeMatchesTheRealVersion() throws IOException {
        final List<String> bad = dependencyProblems(readAll());
        assertTrue(bad.isEmpty(), String.join("; ", bad));
    }

    @Test
    void checkCatchesAStaleRange() throws IOException {
        // the arena failure: bots-brain-basic ^0.7 against bots-core 0.8.0
        final Map<String, ModuleManifest> all = new HashMap<>(readAll());
        assertTrue(all.get("bots-core").version().compareTo(org.l2start.platform.util.Semver.parse("0.8.0")) >= 0);
        assertFalse(org.l2start.platform.util.VersionRange.parse("^0.7").matches(all.get("bots-core").version()));
    }

    @Test
    void sieghardtSoloAndOnlineBootByDefaults() throws IOException {
        final Map<String, ModuleManifest> all = readAll();
        for (String profile : List.of("solo", "online")) {
            final Set<String> on = defaults(all, profile);
            final DependencyResolver.Result r = resolve(all, on);
            assertTrue(r.refused().isEmpty(), profile + " refused: " + r.refused());
            assertTrue(r.warnings().isEmpty(), profile + " warnings: " + r.warnings());
        }
        assertTrue(defaults(all, "solo").containsAll(List.of("bots-core", "bots-brain-basic")), "solo runs the bots");
    }

    @Test
    void arenaServerBoots() throws IOException {
        final Map<String, ModuleManifest> all = readAll();
        final Properties ini = new Properties();
        try (var in = Files.newInputStream(Path.of("docker/overrides/arena/game/config/modules.local.ini"))) {
            ini.load(in);
        }
        final Set<String> on = defaults(all, "online"); // the arena runs with platform profile "online"
        for (String id : ini.stringPropertyNames()) {
            final String v = ini.getProperty(id).trim();
            if (v.equals("on")) {
                on.add(id);
            } else if (v.equals("off")) {
                on.remove(id);
            }
        }
        assertTrue(on.containsAll(List.of("arena", "bots-core", "bots-brain-basic")), "arena modules: " + on);
        final DependencyResolver.Result r = resolve(all, on);
        assertTrue(r.refused().isEmpty(), "arena refused: " + r.refused());
        assertTrue(r.warnings().isEmpty(), "arena warnings: " + r.warnings());
    }
}
