package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/** Defense / lobby buff duration: default 1 hour via {@code DefenseBuffSeconds}. */
class ArenaBuffsTest {
    private static final Path MOD = Path.of("").toAbsolutePath().resolve("modules/arena");

    @Test
    void defaultIsOneHour() {
        assertEquals(3600, ArenaBuffs.DEFAULT_SECONDS);
    }

    @Test
    void secondsClampsNegativeToStockOverrideOff() {
        assertEquals(0, ArenaBuffs.seconds(0), "0 = stock skill duration");
        assertEquals(0, ArenaBuffs.seconds(-5));
        assertEquals(3600, ArenaBuffs.seconds(3600));
        assertEquals(180, ArenaBuffs.seconds(180));
        assertEquals(86400, ArenaBuffs.seconds(86400));
    }

    @Test
    void moduleJsonDefaultIs3600AndReloadable() throws Exception {
        final String json = Files.readString(MOD.resolve("module.json"), StandardCharsets.UTF_8);
        assertTrue(json.contains("\"DefenseBuffSeconds\": { \"type\": \"int\", \"default\": 3600,"),
                "DefenseBuffSeconds default must be 3600 (1 hour)");
        assertTrue(json.contains("\"DefenseBuffSeconds\": { \"type\": \"int\", \"default\": 3600, \"min\": 0, \"max\": 86400, \"reloadable\": true,"),
                "DefenseBuffSeconds must stay reloadable with min 0 / max 86400");
        assertTrue(json.contains("\"DominionBuffSeconds\": { \"type\": \"int\", \"default\": 3600, \"min\": 0, \"max\": 86400, \"reloadable\": true,"),
                "DominionBuffSeconds default must be 3600 (1 hour)");
    }
}
