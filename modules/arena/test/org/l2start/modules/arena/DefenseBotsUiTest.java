package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/** Defense: solo (0 bots) start option, dual gear for BD/SWS, support lineup wiring. */
class DefenseBotsUiTest {
    private static final Path ARENA = Path.of("modules/arena/src/org/l2start/modules/arena");

    @Test
    void lobbyOffersBotsAndSoloStarts() throws Exception {
        final String defense = Files.readString(ARENA.resolve("ArenaDefense.java"), StandardCharsets.UTF_8);
        final String module = Files.readString(ARENA.resolve("ArenaModule.java"), StandardCharsets.UTF_8);
        assertTrue(defense.contains("goBots") && defense.contains("goSolo"));
        assertTrue(defense.contains("goBotsBuffer") && defense.contains("goSoloBuffer"));
        assertTrue(defense.contains("go solo"));
        assertTrue(defense.contains("go buffer") && defense.contains("go solo buffer"));
        assertTrue(defense.contains("start(Player p, boolean withBots)"));
        assertTrue(defense.contains("start(Player p, boolean withBots, boolean withBuffer)"));
        assertTrue(defense.contains("withBots ? fillBots"));
        assertTrue(module.contains("parseDefenseBuffer") && module.contains("parseDefenseBots"));
        assertTrue(module.contains("\"defense\""));
        assertTrue(defense.contains("BotRules.defensePool("));
        assertTrue(defense.contains("defenseBots("));
        assertFalse(defense.contains("BotRules.pool(ctx.config().getString(\"BotClasses\"), Loadouts.classes())"),
            "Defense fill must use defensePool, not the PvP pool");
    }

    @Test
    void bdAndSwsGetDualSwordsByGrade() throws Exception {
        final String defense = Files.readString(ARENA.resolve("ArenaDefense.java"), StandardCharsets.UTF_8);
        assertTrue(defense.contains("BOT_DUAL_SETS"));
        assertTrue(defense.contains("isDualGoal"));
        assertTrue(defense.contains("2516") && defense.contains("2572") && defense.contains("2626")
            && defense.contains("5706") && defense.contains("6580"));
        assertTrue(defense.contains("isDualGoal(m.goal) ? BOT_DUAL_SETS"));
    }

    @Test
    void zeroBotScaleUsesLivePlayersOnly() {
        // With 1 live player and 0 bots, HP step is ×1; with 9 (players+bots) it grows.
        assertTrue(DefenseRules.playerScale(1, 25) == 1.0);
        assertTrue(DefenseRules.mobHpScale(1, 25, 65) == 0.65);
        assertTrue(DefenseRules.playerScale(9, 25) > DefenseRules.playerScale(1, 25));
    }
}
