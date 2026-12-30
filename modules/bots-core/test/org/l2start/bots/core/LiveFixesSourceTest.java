package org.l2start.bots.core;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;

/** Wiring checks for fixes found in the live test (stock behaviour that unit tests cannot run). */
class LiveFixesSourceTest {
    static String read(String p) throws Exception {
        return Files.readString(Path.of(p));
    }

    /** Clan notifies ON_PLAYER_CLAN_JOIN/LEFT on the global container only: a players-container listener never fired. */
    @Test
    void clanEventsAreGlobal() throws Exception {
        final String clan = read("core/java/org/l2jmobius/gameserver/entity/clan/Clan.java");
        assertTrue(clan.contains("notifyEventAsync(new OnPlayerClanJoin(member, this));"));
        assertTrue(clan.contains("notifyEventAsync(new OnPlayerClanLeft(exMember, this));"));
        final String m = read("modules/bots-core/src/org/l2start/bots/core/BotsCoreModule.java").replaceAll("\\s+", " ");
        assertTrue(m.contains("OnPlayerClanJoin> onGlobal("));
        assertTrue(m.contains("OnPlayerClanLeft> onGlobal("));
        assertFalse(m.contains("OnPlayerClanJoin> onPlayers("));
        assertFalse(m.contains("OnPlayerClanLeft> onPlayers("));
    }

    /** Class/level are stored with the skills given in prepare (else: "has invalid skill" after a server stop). */
    @Test
    void prepareStoresClassWithSkills() throws Exception {
        final String s = read("modules/bots-core/src/org/l2start/bots/core/Materializer.java");
        final int give = s.indexOf("giveAvailableSkills(");
        final int persist = s.indexOf("persist(p);");
        assertTrue((give > 0) && (persist > give));
        assertTrue(s.contains("p.store(false);"));
    }

    /**
     * Instance doors (Defense / Dominion / arena): bot geo must use the bot's instance id, not world 0 —
     * otherwise closed world copies of the same door template block path checks past open instance gates.
     */
    @Test
    void mobiusGeoUsesBotInstanceForDoorChecks() throws Exception {
        final String geo = read("modules/bots-core/src/org/l2start/bots/core/MobiusGeo.java");
        assertTrue(geo.contains("MobiusGeo(int instanceId)"));
        assertTrue(geo.contains("canMoveToTarget(a.x(), a.y(), a.z(), b.x(), b.y(), b.z(), instanceId)"));
        assertFalse(geo.contains("canMoveToTarget(a.x(), a.y(), a.z(), b.x(), b.y(), b.z(), 0)"));
        final String view = read("modules/bots-core/src/org/l2start/bots/core/MobiusWorldView.java");
        assertTrue(view.contains("p.getInstanceId()"));
        assertTrue(view.contains("new MobiusGeo(iid)"));
        assertTrue(view.contains("MobiusGeo.INSTANCE"));
    }

    /**
     * Live bots never receive OnPlayerChat from another bot's sayParty — Defense gather must use ArenaFightBoard,
     * not BotEvent.Chat on the BD/SWS warn line.
     */
    @Test
    void defenseBuffGatherUsesSharedBoardNotBotChat() throws Exception {
        final String board = read("modules/bots-core/src/org/l2start/bots/core/ArenaFightBoard.java");
        assertTrue(board.contains("BUFF_GATHERS"));
        assertTrue(board.contains("tryBuffGather"));
        final String brain = read("modules/bots-brain-basic/src/org/l2start/bots/brain/basic/BasicBrain.java");
        assertTrue(brain.contains("tryArenaBuffGather"));
        assertTrue(brain.contains("arenaBuffGather"));
        assertFalse(brain.contains("WAVE_BUFF_WARN.equals(text)"));
        final String say = read("modules/bots-core/src/org/l2start/bots/core/MobiusActuators.java");
        assertTrue(say.contains("broadcastCreatureSay"));
        assertTrue(say.contains("text.length() <= 100"));
        final String cmds = read("modules/bots-brain-basic/src/org/l2start/bots/brain/basic/DefenseCommands.java");
        assertTrue(cmds.contains("HELP_TEXT"));
        assertTrue(cmds.indexOf("100") > 0 || cmds.contains("≤100") || cmds.contains("<=100") || cmds.contains(">100"));
    }

    /** Hunter / RB prepare stocks class-skill reagents after cleanup; olympiad path is untouched. */
    @Test
    void hunterPrepareStocksSkillReagentsOlympiadDoesNot() throws Exception {
        final String s = read("modules/bots-core/src/org/l2start/bots/core/Materializer.java");
        final int cleanup = s.indexOf("cleanup(p, pk);");
        final int hunter = s.indexOf("skillReagents(p)");
        final int olympiad = s.indexOf("olympiadShots(p)");
        assertTrue((cleanup > 0) && (hunter > cleanup), "reagents must come after cleanup or they vanish");
        assertTrue(s.contains("if (!olympiad)"));
        assertTrue(olympiad > 0);
        assertTrue(s.contains("p.getSkills().get(1148)")); // olympiad still only Death Spike bones
        final String recruit = read("modules/bots-core/src/org/l2start/bots/core/RbRecruit.java");
        assertTrue(recruit.contains("restockReagents(r)"));
        assertTrue(recruit.contains("restockRbTankShots(p)"));
        assertTrue(s.contains("String restockRbTankShots(Player p)"));
        assertTrue(s.contains("SPIRITSHOTS_PLAIN[a]")); // olympiad still regular SPS
        assertTrue(s.contains("private String olympiadShots(Player p)"));
        assertFalse(s.contains("restockRbTankShots(p);"), "hunter prepare must not call tank SPS restock");
    }
}
