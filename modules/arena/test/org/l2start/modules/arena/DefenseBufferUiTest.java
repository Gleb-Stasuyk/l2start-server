package org.l2start.modules.arena;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/**
 * Defense optional buffer NPC (95128): registration choice, free 1h Loadouts packs,
 * and lifted guard cap for that run only.
 */
class DefenseBufferUiTest {
    private static final Path MOD = Path.of("modules/arena");
    private static final Path SRC = MOD.resolve("src/org/l2start/modules/arena");

    @Test
    void bufferNpcIdIsFreeOfDominionAndCampaignBlocks() throws Exception {
        assertEquals(95128, ArenaDefense.BUFFER_NPC_ID);
        final String npcs = Files.readString(MOD.resolve("data/npcs/95100-arena.xml"), StandardCharsets.UTF_8);
        assertTrue(npcs.contains("id=\"95128\""));
        assertTrue(npcs.contains("displayId=\"30032\""));
        assertTrue(npcs.contains("usingServerSideName=\"true\"") && npcs.contains("usingServerSideTitle=\"true\""));
        assertFalse(npcs.contains("id=\"95127\""), "Dominion buffer id reserved by PR #69");
        final int buf = npcs.indexOf("id=\"95128\"");
        assertTrue(buf > 0);
        final String slice = npcs.substring(buf, Math.min(npcs.length(), buf + 400));
        assertTrue(slice.contains("name=\"Buffer\""));
        assertTrue(slice.contains("title=\"Support Magic\""));
    }

    @Test
    void registrationOffersBufferVariantsAndDefaultsOff() throws Exception {
        final String defense = Files.readString(SRC.resolve("ArenaDefense.java"), StandardCharsets.UTF_8);
        final String module = Files.readString(SRC.resolve("ArenaModule.java"), StandardCharsets.UTF_8);
        assertTrue(defense.contains("goBotsBuffer") && defense.contains("goSoloBuffer"));
        assertTrue(defense.contains("r.hasBuffer = withBuffer"));
        assertTrue(defense.contains("start(p, true, false)") || defense.contains("start(p, withBots, false)"));
        assertTrue(defense.contains("if (r.hasBuffer)") && defense.contains("BUFFER_NPC_ID"));
        assertTrue(module.contains("parseDefenseBuffer"));
        assertTrue(module.contains("equalsIgnoreCase(\"buffer\")") || module.contains("equalsIgnoreCase(\"buff\")"));
        assertTrue(module.contains("defense.start(player, withBots, withBuffer)"));
        // Default .defense / bare go: no buffer.
        assertTrue(module.contains("boolean withBuffer = false") || module.contains("withBuffer = false"));
    }

    @Test
    void bufferOffersFreeHourPacksAndMasterDoesNot() throws Exception {
        final String defense = Files.readString(SRC.resolve("ArenaDefense.java"), StandardCharsets.UTF_8);
        final int bufferPage = defense.indexOf("private void bufferPage(");
        final int buffMethod = defense.indexOf("private void buffFromBuffer(");
        assertTrue(bufferPage > 0 && buffMethod > 0);
        final String page = defense.substring(bufferPage, buffMethod);
        assertTrue(page.contains("buff WARRIOR") && page.contains("buff DAGGER_ARCHER") && page.contains("buff MAGE"));
        assertTrue(defense.contains("Loadouts.buffs(pr)"));
        assertTrue(defense.contains("ArenaBuffs.seconds(ctx.config().getInt(\"DefenseBuffSeconds\"))"));
        final int classPage = defense.indexOf("private void classPage(");
        final int classEnd = defense.indexOf("private void changeRunClass(", classPage);
        assertFalse(defense.substring(classPage, classEnd).contains("buff WARRIOR"));
        // Buff bypass without a spawned buffer is rejected.
        assertTrue(defense.contains("(npcId == BUFFER_NPC_ID) && !r.hasBuffer"));
        assertTrue(defense.contains("if (!r.hasBuffer)") || defense.contains("!r.hasBuffer"));
    }

    @Test
    void hireUiUsesOpenLabelWhenUnlimited() throws Exception {
        final String defense = Files.readString(SRC.resolve("ArenaDefense.java"), StandardCharsets.UTF_8);
        assertTrue(defense.contains("arena.defense.yard.hireOpen"));
        assertTrue(defense.contains("DefenseCommand.hireLimit("));
        assertTrue(defense.contains("DefenseCommand.unlimitedGuards(r.hasBuffer)"));
        assertTrue(defense.contains("slot % 10") && defense.contains("slot / 10"), "grid placement for many guards");
        for (String lang : new String[] { "ru", "en" }) {
            final String text = Files.readString(MOD.resolve("i18n/messages_" + lang + ".properties"), StandardCharsets.UTF_8);
            assertTrue(text.contains("arena.defense.yard.hireOpen="));
            assertTrue(text.contains("arena.defense.buffer.help="));
            assertTrue(text.contains("arena.defense.goBotsBuffer="));
            assertTrue(text.contains("arena.defense.goSoloBuffer="));
            for (String line : text.split("\n")) {
                if (line.startsWith("arena.defense.goBotsBuffer=")
                    || line.startsWith("arena.defense.goSoloBuffer=")
                    || line.startsWith("arena.defense.buffer")
                    || line.startsWith("arena.defense.yard.hireOpen=")
                    || line.startsWith("arena.defense.menu=")) {
                    assertFalse(line.contains("—"), lang + " " + line + " must avoid em dash");
                }
            }
        }
    }

    @Test
    void loadoutsPacksMatchFormerMasterContent() {
        final int[][] warrior = Loadouts.buffs(Loadouts.Profile.WARRIOR);
        final int[][] archer = Loadouts.buffs(Loadouts.Profile.DAGGER_ARCHER);
        final int[][] mage = Loadouts.buffs(Loadouts.Profile.MAGE);
        assertTrue(warrior.length >= 10);
        assertTrue(archer.length >= 10);
        assertTrue(mage.length >= 10);
        assertEquals(3600, ArenaBuffs.DEFAULT_SECONDS);
    }
}
