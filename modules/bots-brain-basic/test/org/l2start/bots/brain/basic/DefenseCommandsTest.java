package org.l2start.bots.brain.basic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.l2start.bots.api.PartyMember;
import org.l2start.bots.api.Pos;
import org.l2start.bots.api.SkillView;
import org.l2start.bots.testkit.BrainHarness;
import org.l2start.bots.testkit.FakeWorld;

/** Defense party-chat commands and gather spots for allied bots. */
class DefenseCommandsTest {
    private static final Pos HOLD = new Pos(BasicBrainTest.TOWN.x() + 8_000, BasicBrainTest.TOWN.y(), 0);

    @Test
    void parseExactCaseInsensitiveOnly() {
        assertEquals(DefenseCommands.Command.FOLLOW, DefenseCommands.parse("за мной"));
        assertEquals(DefenseCommands.Command.FOLLOW, DefenseCommands.parse("FOLLOW"));
        assertEquals(DefenseCommands.Command.COME, DefenseCommands.parse("ко мне"));
        assertEquals(DefenseCommands.Command.COME, DefenseCommands.parse("come"));
        assertEquals(DefenseCommands.Command.HOLD, DefenseCommands.parse("стой"));
        assertEquals(DefenseCommands.Command.HOLD, DefenseCommands.parse("hold"));
        assertEquals(DefenseCommands.Command.ASSIST, DefenseCommands.parse("атака"));
        assertEquals(DefenseCommands.Command.ASSIST, DefenseCommands.parse("assist"));
        assertEquals(DefenseCommands.Command.AUTO, DefenseCommands.parse("свободно"));
        assertEquals(DefenseCommands.Command.AUTO, DefenseCommands.parse("auto"));
        assertEquals(DefenseCommands.Command.BUFF, DefenseCommands.parse("баф"));
        assertEquals(DefenseCommands.Command.BUFF, DefenseCommands.parse("buff"));
        assertEquals(DefenseCommands.Command.HELP, DefenseCommands.parse("помощь"));
        assertEquals(DefenseCommands.Command.HELP, DefenseCommands.parse("help"));
        // Normal chat must not trigger (exact match only).
        assertEquals(DefenseCommands.Command.NONE, DefenseCommands.parse("давай за мной быстрее"));
        assertEquals(DefenseCommands.Command.NONE, DefenseCommands.parse("бафни пж"));
        assertEquals(DefenseCommands.Command.NONE, DefenseCommands.parse("hold the line"));
        assertEquals(DefenseCommands.Command.NONE, DefenseCommands.parse(""));
        assertEquals(DefenseCommands.Command.NONE, DefenseCommands.parse(null));
    }

    @Test
    void gatherSpotsAreDistinctInsideSongRange() {
        final Pos center = new Pos(82000, -16000, -1800);
        final Pos a = BasicBrain.gatherSpot(center, 10, 99);
        final Pos b = BasicBrain.gatherSpot(center, 11, 99);
        assertNotEquals(a, b);
        assertTrue(a.distance2d(center) < BasicBrain.WAVE_GATHER_RANGE);
        assertTrue(b.distance2d(center) < BasicBrain.WAVE_GATHER_RANGE);
        assertTrue(a.distance2d(b) > 40, "spots must not stack: " + a + " " + b);
    }

    @Test
    void helpCommandListsAcceptedKeys() {
        final FakeWorld w = holdWorld(90);
        final BrainHarness h = harness(w, 71);
        w.setParty(player(beside(w, 80), 2));
        w.chatFrom("PARTY", 900, "Gleb", "помощь");
        h.run(1_000);
        assertTrue(w.chat.stream().anyMatch(c -> c.startsWith("party:") && c.contains("за мной") && c.contains("баф")),
            "help reply: " + w.chat);
        assertTrue(w.chat.stream().anyMatch(c -> c.contains(DefenseCommands.HELP_TEXT) || c.contains("follow")),
            "help lists aliases: " + w.chat);
    }

    @Test
    void holdCommandStopsNearSpot() {
        final FakeWorld w = holdWorld(90);
        final BrainHarness h = harness(w, 72);
        final Pos start = w.pos();
        w.setParty(player(beside(w, 80), 2));
        w.chatFrom("PARTY", 900, "Gleb", "стой");
        h.run(2_000);
        assertTrue(w.pos().distance2d(start) < 120, "hold must stay near issue point: " + start + " -> " + w.pos());
    }

    @Test
    void buffCommandTriggersRebuffWhenEffectStillUpByBlindTimerWouldBlock() {
        final FakeWorld w = holdWorld(98);
        w.addSkill(1068, SkillView.Kind.OTHER, 20, 2000); // Might
        final BrainHarness h = harness(w, 73);
        w.setParty(player(beside(w, 100), 2));
        w.setMp(w.maxMp());
        h.run(8_000);
        assertTrue(w.partyCasts.stream().anyMatch(c -> c.startsWith("1068>")), "initial Might: " + w.partyCasts);
        final int before = w.partyCasts.size();
        // Effect still has ~20 min left; blind 18-min partyBuffed would also block — «баф» must clear and renew by asked threshold.
        w.putEffect(900, 1068, 30); // 30 s left < REBUFF_ASKED_SEC (5 min) when asked
        w.chatFrom("PARTY", 900, "Gleb", "баф");
        h.run(8_000);
        assertTrue(w.partyCasts.size() > before, "rebuff after баф: " + w.partyCasts.subList(before, w.partyCasts.size()));
    }

    @Test
    void doesNotRecastWhileBuffHasPlentyOfTimeLeft() {
        final FakeWorld w = holdWorld(98);
        w.addSkill(1068, SkillView.Kind.OTHER, 20, 2000);
        final BrainHarness h = harness(w, 74);
        w.setParty(player(beside(w, 100), 2));
        w.setMp(w.maxMp());
        w.putEffect(900, 1068, 15 * 60); // 15 minutes left
        h.run(8_000);
        assertTrue(w.partyCasts.stream().noneMatch(c -> c.startsWith("1068>")),
            "must not recast Might with 15 min left: " + w.partyCasts);
    }

    @Test
    void gatherOnBuffWarnFromBladedancer() {
        final FakeWorld w = holdWorld(90); // Phoenix Knight — not the announcer
        final BrainHarness h = harness(w, 75);
        final Pos far = new Pos(HOLD.x() + 600, HOLD.y(), 0);
        w.setParty(new PartyMember(901, "BD", 107, 40, far, 600, 100, 100, false, 0, true, true, false));
        w.chatFrom("PARTY", 901, "BD", BasicBrain.WAVE_BUFF_WARN);
        h.run(4_000);
        assertTrue(w.pos().distance2d(far) < 400, "must run toward BD for gather: " + w.pos() + " bd=" + far);
        assertTrue(w.pos().distance2d(BasicBrain.gatherSpot(far, FakeWorld.SELF_ID, 901)) < 150
            || w.pos().distance2d(far) < 350, "near gather spot: " + w.pos());
    }

    private static FakeWorld holdWorld(int classId) {
        final FakeWorld w = new FakeWorld(classId, BasicBrainTest.TOWN, false);
        w.teleport(HOLD);
        w.classId = classId;
        w.arenaPve = true;
        w.arenaGo = false;
        w.setPeace(false);
        w.setLevel(40);
        return w;
    }

    private static BrainHarness harness(FakeWorld w, long seed) {
        final BasicBrain b = new BasicBrain(1, BasicBrainTest.zones(), BasicBrainTest.VILLAGES, new MobClaims());
        return new BrainHarness(b, BasicBrainTest.info(false), w, seed);
    }

    private static PartyMember player(Pos at, int classId) {
        return new PartyMember(900, "Gleb", classId, 40, at, 0, 100, 100, false, 0, true, false, false);
    }

    private static Pos beside(FakeWorld w, int dx) {
        return new Pos(w.pos().x() + dx, w.pos().y(), 0);
    }
}
