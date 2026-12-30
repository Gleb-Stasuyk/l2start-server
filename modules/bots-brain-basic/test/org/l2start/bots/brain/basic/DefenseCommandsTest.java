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
    void helpTextFitsSayPartyLimit() {
        assertTrue(DefenseCommands.HELP_TEXT.length() <= 100,
            "sayParty rejects >100 chars: len=" + DefenseCommands.HELP_TEXT.length());
    }

    @Test
    void gatherSpotsUsePartyIndexNotObjectHash() {
        final Pos center = new Pos(82000, -16000, -1800);
        final Pos a = BasicBrain.gatherSpot(center, 0, 9);
        final Pos b = BasicBrain.gatherSpot(center, 1, 9);
        final Pos c = BasicBrain.gatherSpot(center, 8, 9);
        assertNotEquals(a, b);
        assertNotEquals(b, c);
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
        // Effect still has time left under REBUFF_ASKED_SEC (45 s) — «баф» must renew.
        w.putEffect(900, 1068, 30);
        w.chatFrom("PARTY", 900, "Gleb", "баф");
        h.run(8_000);
        assertTrue(w.partyCasts.size() > before, "rebuff after баф: " + w.partyCasts.subList(before, w.partyCasts.size()));
    }

    @Test
    void buffCommandDoesNotRecastFreshBuff() {
        final FakeWorld w = holdWorld(98);
        w.addSkill(1068, SkillView.Kind.OTHER, 20, 2000);
        final BrainHarness h = harness(w, 76);
        w.setParty(player(beside(w, 100), 2));
        w.setMp(w.maxMp());
        w.putEffect(900, 1068, 90); // 90 s left > REBUFF_ASKED_SEC (45)
        w.chatFrom("PARTY", 900, "Gleb", "баф");
        h.run(8_000);
        assertTrue(w.partyCasts.stream().noneMatch(c -> c.startsWith("1068>")),
            "must not recast Might with 90 s left after баф: " + w.partyCasts);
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
    void gatherOnBoardBuffGatherNotChat() {
        final FakeWorld w = holdWorld(90); // Phoenix Knight — not the announcer
        w.arenaWaveFight = true;
        final BrainHarness h = harness(w, 75);
        // Outside WAVE_GATHER_RANGE (900) — only then the bot runs in.
        final Pos far = new Pos(HOLD.x() + 1200, HOLD.y(), 0);
        w.setParty(new PartyMember(901, "BD", 107, 40, far, 1200, 100, 100, false, 0, true, true, false));
        // Live path: board gather, not BotEvent.Chat (bots never hear sayParty).
        w.arenaBuffGather = new org.l2start.bots.arena.ArenaFight.BuffGather(901, w.now() + 5000, w.now() + 40_000);
        h.run(6_000);
        assertTrue(w.pos().distance2d(far) <= BasicBrain.WAVE_GATHER_RANGE + 50,
            "must enter song range toward BD: dist=" + w.pos().distance2d(far) + " " + w.pos() + " bd=" + far);
    }

    @Test
    void gatherSlotsIncludeSelfWhenPartyExcludesSelf() {
        final FakeWorld w = holdWorld(90);
        // Live MobiusWorldView.party() never lists self. Ids 1 and 10 collide on floorMod(id, 9).
        w.setParty(new PartyMember(10, "Mate", 2, 40, beside(w, 80), 0, 100, 100, false, 0, true, true, false));
        assertTrue(w.view().party().stream().noneMatch(m -> m.objectId() == FakeWorld.SELF_ID),
            "FakeWorld.party() must exclude self like MobiusWorldView");
        final int selfSlot = BasicBrain.gatherSlot(w.view(), FakeWorld.SELF_ID, FakeWorld.SELF_ID);
        final int mateSlot = BasicBrain.gatherSlot(w.view(), FakeWorld.SELF_ID, 10);
        assertTrue(selfSlot != mateSlot, "slots must differ: self=" + selfSlot + " mate=" + mateSlot);
        final Pos center = HOLD;
        assertTrue(BasicBrain.gatherSpot(center, selfSlot, BasicBrain.gatherPartySize(w.view(), FakeWorld.SELF_ID))
            .distance2d(BasicBrain.gatherSpot(center, mateSlot, BasicBrain.gatherPartySize(w.view(), FakeWorld.SELF_ID))) > 40);
    }

    @Test
    void holdStaysPutWhenNoTargetDuringWave() {
        final FakeWorld w = holdWorld(90);
        w.arenaGo = true;
        final BrainHarness h = harness(w, 78);
        final Pos start = w.pos();
        w.setParty(player(new Pos(start.x() + 500, start.y(), 0), 2));
        w.chatFrom("PARTY", 900, "Gleb", "стой");
        h.run(2_500);
        assertTrue(w.pos().distance2d(start) < 80, "HOLD must not walk to mate: " + start + " -> " + w.pos());
    }

    @Test
    void blockedGatherSpotFallsBackNearOwner() {
        final FakeWorld w = holdWorld(90);
        w.arenaWaveFight = true; // songs/gather only in Phase.FIGHT
        final BrainHarness h = harness(w, 79);
        // Outside WAVE_GATHER_RANGE (900) so the bot must come in.
        final Pos bd = new Pos(HOLD.x() + 1200, HOLD.y(), 0);
        w.setParty(new PartyMember(901, "BD", 107, 40, bd, 1200, 100, 100, false, 0, true, true, false));
        w.arenaBuffGather = new org.l2start.bots.arena.ArenaFight.BuffGather(901, w.now() + 5000, w.now() + 12_000);
        final int slot = BasicBrain.gatherSlot(w.view(), FakeWorld.SELF_ID, FakeWorld.SELF_ID);
        final Pos blocked = BasicBrain.gatherSpot(bd, slot, BasicBrain.gatherPartySize(w.view(), FakeWorld.SELF_ID));
        w.addWall(blocked.x() - 30, blocked.y() - 30, blocked.x() + 30, blocked.y() + 30);
        h.run(8_000);
        assertTrue(w.pos().distance2d(bd) <= BasicBrain.WAVE_GATHER_RANGE + 50,
            "must enter song range (fallback near BD): dist=" + w.pos().distance2d(bd) + " " + w.pos() + " bd=" + bd);
    }

    @Test
    void assistClosesOnFarTarget() {
        final FakeWorld w = holdWorld(90);
        w.arenaGo = true;
        final Pos farMob = new Pos(HOLD.x() + 1500, HOLD.y(), 0);
        final FakeWorld.Mob mob = w.addMob(50, 40, farMob);
        w.arenaMobs.add(mob.objectId);
        final BrainHarness h = harness(w, 77);
        w.setParty(new PartyMember(900, "Gleb", 2, 40, beside(w, 80), 0, 100, 100, false, mob.objectId, true, false, false));
        w.chatFrom("PARTY", 900, "Gleb", "атака");
        h.run(6_000);
        assertTrue(w.pos().distance2d(farMob) < 900,
            "ASSIST must walk to far target, not mate: " + w.pos() + " mob=" + farMob);
    }

    private static FakeWorld holdWorld(int classId) {
        final FakeWorld w = new FakeWorld(classId, BasicBrainTest.TOWN, false);
        w.teleport(HOLD);
        w.classId = classId;
        w.arenaPve = true;
        w.arenaDefense = true;
        w.arenaGameId = 42;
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
