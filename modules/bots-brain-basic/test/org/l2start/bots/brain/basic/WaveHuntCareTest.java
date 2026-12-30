package org.l2start.bots.brain.basic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.l2start.bots.api.PartyMember;
import org.l2start.bots.api.Pos;
import org.l2start.bots.api.SkillView;
import org.l2start.bots.testkit.BrainHarness;
import org.l2start.bots.testkit.FakeWorld;

/**
 * Defense hold / mid-wave: BD dances, SWS songs and PP buffs via partyCare; gather is board-arbitrated.
 */
class WaveHuntCareTest {
    /**
     * Hold spot away from the fake town centre so {@link FakeWorld#runUntil} does not flip peaceZone
     * back on (Defense / Waves holds are not peace zones).
     */
    private static final Pos HOLD = new Pos(BasicBrainTest.TOWN.x() + 8_000, BasicBrainTest.TOWN.y(), 0);

    @Test
    void bladedancerDancesOnHold() {
        final FakeWorld w = holdWorld(107);
        w.addSkill(271, SkillView.Kind.OTHER, 20, 2000); // Dance of the Warrior
        final BrainHarness h = harness(w, 61);
        w.setParty(mate(beside(w, 100), 2)); // melee mate
        w.setMp(w.maxMp());
        h.run(BasicBrain.WAVE_BUFF_WARN_MS - 200);
        assertEquals(1, w.chat.stream().filter(c -> c.equals("party:" + BasicBrain.WAVE_BUFF_WARN)).count(), "BD announces once: " + w.chat);
        assertTrue(w.partyCasts.isEmpty(), "no cast during the warning delay: " + w.partyCasts);
        assertTrue(w.arenaBuffGather != null && w.arenaBuffGather.atObjectId() == FakeWorld.SELF_ID, "board gather claimed");
        h.run(8_000);
        assertTrue(w.partyCasts.stream().anyMatch(c -> c.startsWith("271>")), "BD dance after delay: " + w.partyCasts + " " + h.notes());
        assertEquals(1, w.chat.stream().filter(c -> c.equals("party:" + BasicBrain.WAVE_BUFF_WARN)).count(), "BD announces once: " + w.chat);
    }

    @Test
    void swordsingerSingsOnHold() {
        final FakeWorld w = holdWorld(100);
        w.addSkill(269, SkillView.Kind.OTHER, 20, 2000); // Song of Hunter
        final BrainHarness h = harness(w, 62);
        w.setParty(mate(beside(w, 100), 2));
        w.setMp(w.maxMp());
        h.run(BasicBrain.WAVE_BUFF_WARN_MS - 200);
        assertEquals(1, w.chat.stream().filter(c -> c.equals("party:" + BasicBrain.WAVE_BUFF_WARN)).count(), "SWS announces once: " + w.chat);
        assertTrue(w.partyCasts.isEmpty(), "no cast during the warning delay: " + w.partyCasts);
        h.run(8_000);
        assertTrue(w.partyCasts.stream().anyMatch(c -> c.startsWith("269>")), "SWS song after delay: " + w.partyCasts + " " + h.notes());
        assertEquals(1, w.chat.stream().filter(c -> c.equals("party:" + BasicBrain.WAVE_BUFF_WARN)).count(), "SWS announces once: " + w.chat);
    }

    @Test
    void prophetBuffsOnHold() {
        final FakeWorld w = holdWorld(98);
        w.addSkill(1068, SkillView.Kind.OTHER, 20, 2000); // Might
        final BrainHarness h = harness(w, 63);
        w.setParty(mate(beside(w, 100), 2));
        w.setMp(w.maxMp());
        h.run(8_000);
        assertTrue(w.partyCasts.stream().anyMatch(c -> c.startsWith("1068>")), "PP buff on hold: " + w.partyCasts + " " + h.notes());
        assertFalse(w.chat.stream().anyMatch(c -> c.equals("party:" + BasicBrain.WAVE_BUFF_WARN)), "PP does not announce: " + w.chat);
    }

    @Test
    void bladedancerWarnsMidWaveOncePerCycle() {
        final FakeWorld w = holdWorld(107);
        w.arenaGo = true;
        w.addSkill(271, SkillView.Kind.OTHER, 20, 2000);
        final BrainHarness h = harness(w, 64);
        w.setParty(mate(beside(w, 100), 2));
        w.setMp(w.maxMp());
        h.run(BasicBrain.WAVE_BUFF_WARN_MS - 200);
        assertEquals(1, w.chat.stream().filter(c -> c.equals("party:" + BasicBrain.WAVE_BUFF_WARN)).count(),
            "mid-wave warn: " + w.chat);
        assertTrue(w.partyCasts.isEmpty(), "no cast during mid-wave warn: " + w.partyCasts);
        h.run(8_000);
        assertTrue(w.partyCasts.stream().anyMatch(c -> c.startsWith("271>")), "dance mid-wave: " + w.partyCasts);
        assertEquals(1, w.chat.stream().filter(c -> c.equals("party:" + BasicBrain.WAVE_BUFF_WARN)).count(),
            "one warn per cycle: " + w.chat);
    }

    @Test
    void bdAndSwsDoNotBothClaimGather() {
        final FakeWorld shared = holdWorld(107);
        shared.addSkill(271, SkillView.Kind.OTHER, 20, 2000);
        final BrainHarness bd = harness(shared, 65);
        shared.setParty(mate(beside(shared, 100), 2));
        shared.setMp(shared.maxMp());
        bd.run(500);
        assertTrue(shared.arenaBuffGather != null, "BD claimed gather");
        final int owner = shared.arenaBuffGather.atObjectId();
        // Second claim from another id must fail while hold is active.
        assertFalse(shared.view().tryArenaBuffGather(owner + 1, shared.now() + 5000, shared.now() + 40_000));
        assertEquals(owner, shared.arenaBuffGather.atObjectId());
    }

    private static FakeWorld holdWorld(int classId) {
        final FakeWorld w = new FakeWorld(classId, BasicBrainTest.TOWN, false);
        w.teleport(HOLD);
        w.classId = classId;
        w.arenaPve = true;
        w.arenaDefense = true;
        w.arenaGameId = 42;
        w.arenaGo = false; // hold between waves
        w.setPeace(false);
        w.setLevel(40);
        return w;
    }

    private static BrainHarness harness(FakeWorld w, long seed) {
        final BasicBrain b = new BasicBrain(1, BasicBrainTest.zones(), BasicBrainTest.VILLAGES, new MobClaims());
        return new BrainHarness(b, BasicBrainTest.info(false), w, seed);
    }

    private static PartyMember mate(Pos at, int classId) {
        return new PartyMember(900, "Mate", classId, 40, at, 0, 100, 100, false, 0, true);
    }

    private static Pos beside(FakeWorld w, int dx) {
        return new Pos(w.pos().x() + dx, w.pos().y(), 0);
    }
}
