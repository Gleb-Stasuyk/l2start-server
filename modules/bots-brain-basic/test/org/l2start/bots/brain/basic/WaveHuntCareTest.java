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
 * Songs/dances require {@link FakeWorld#arenaWaveFight} (Phase.FIGHT); ordinary long buffs do not.
 */
class WaveHuntCareTest {
    /**
     * Hold spot away from the fake town centre so {@link FakeWorld#runUntil} does not flip peaceZone
     * back on (Defense / Waves holds are not peace zones).
     */
    private static final Pos HOLD = new Pos(BasicBrainTest.TOWN.x() + 8_000, BasicBrainTest.TOWN.y(), 0);

    @Test
    void songAffectRangeHasSafeGatherMargin() {
        assertEquals(1000, BasicBrain.WAVE_SONG_AFFECT_RANGE, "Interlude song/dance affectRange");
        assertEquals(900, BasicBrain.WAVE_GATHER_RANGE, "safe margin inside affectRange");
        assertTrue(BasicBrain.WAVE_GATHER_RANGE < BasicBrain.WAVE_SONG_AFFECT_RANGE);
    }

    @Test
    void bladedancerDancesDuringWave() {
        final FakeWorld w = waveWorld(107);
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
    void swordsingerSingsDuringWave() {
        final FakeWorld w = waveWorld(100);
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
    void bladedancerDoesNotDanceBetweenWaves() {
        final FakeWorld w = breakWorld(107);
        w.addSkill(271, SkillView.Kind.OTHER, 20, 2000);
        final BrainHarness h = harness(w, 85);
        w.setParty(mate(beside(w, 100), 2));
        w.setMp(w.maxMp());
        h.run(BasicBrain.WAVE_BUFF_WARN_MS + 8_000);
        assertFalse(w.chat.stream().anyMatch(c -> c.equals("party:" + BasicBrain.WAVE_BUFF_WARN)), "no song warn between waves: " + w.chat);
        assertTrue(w.partyCasts.stream().noneMatch(c -> c.startsWith("271>")), "no dance between waves: " + w.partyCasts);
    }

    @Test
    void prophetBuffsOnHold() {
        final FakeWorld w = breakWorld(98);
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
        final FakeWorld w = waveWorld(107);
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
    void ownerFinishesCycleWithNearbyMob() {
        final FakeWorld w = waveWorld(107);
        w.arenaGo = true;
        w.addSkill(271, SkillView.Kind.OTHER, 20, 2000);
        w.addMob(2, 20, beside(w, 200));
        w.arenaMobs.add(w.mobs().values().iterator().next().objectId);
        final BrainHarness h = harness(w, 66);
        w.setParty(mate(beside(w, 100), 2));
        w.setMp(w.maxMp());
        h.run(BasicBrain.WAVE_BUFF_WARN_MS + 6_000);
        assertTrue(w.partyCasts.stream().anyMatch(c -> c.startsWith("271>")),
            "owner must finish dance with mob nearby: " + w.partyCasts + " " + h.notes());
    }

    @Test
    void gatherReleasesWhenOwnerCannotCast() {
        final FakeWorld w = waveWorld(107);
        w.addSkill(271, SkillView.Kind.OTHER, 20, 2000);
        final BrainHarness h = harness(w, 67);
        w.setParty(mate(beside(w, 100), 2));
        w.setMp(w.maxMp());
        h.run(800);
        w.setMp(w.maxMp() * 0.2); // below 50% — cycle must not freeze the party
        h.run(BasicBrain.WAVE_BUFF_WARN_MS + 3_000);
        assertTrue((w.arenaBuffGather == null) || (w.arenaBuffGather.holdUntil() <= w.now()),
            "gather must end when owner cannot cast: " + w.arenaBuffGather);
    }

    @Test
    void secondDancerCastsDuringOwnerGather() {
        final FakeWorld w = waveWorld(100); // SWS
        w.addSkill(269, SkillView.Kind.OTHER, 20, 2000);
        final BrainHarness h = harness(w, 68);
        final Pos bd = beside(w, 80);
        w.setParty(new PartyMember(901, "BD", 107, 40, bd, 80, 100, 100, false, 0, true, true, false));
        w.setMp(w.maxMp());
        w.arenaBuffGather = new org.l2start.bots.arena.ArenaFight.BuffGather(901, w.now() + 100, w.now() + 12_000);
        h.run(6_000);
        assertTrue(w.partyCasts.stream().anyMatch(c -> c.startsWith("269>")),
            "second dancer must cast in the same window: " + w.partyCasts + " " + h.notes());
    }

    @Test
    void prophetDoesNotBuffBeyondCastRange() {
        final FakeWorld w = breakWorld(98);
        w.addSkill(1068, SkillView.Kind.OTHER, 20, 2000); // FakeWorld OTHER range 600
        final BrainHarness h = harness(w, 69);
        w.setParty(mate(beside(w, 900), 2));
        w.setMp(w.maxMp());
        h.run(6_000);
        assertTrue(w.partyCasts.stream().noneMatch(c -> c.startsWith("1068>")),
            "PP must not cast Might at 900: " + w.partyCasts);
    }

    @Test
    void failedCastDoesNotBlockLaterExpiry() {
        final FakeWorld w = breakWorld(98);
        w.addSkill(1068, SkillView.Kind.OTHER, 20, 2000);
        final BrainHarness h = harness(w, 70);
        w.setParty(player(beside(w, 100), 2));
        w.setMp(w.maxMp());
        w.buffCastsDoNotLand = true;
        h.run(8_000);
        assertTrue(w.partyCasts.stream().anyMatch(c -> c.startsWith("1068>")), "first attempt: " + w.partyCasts);
        w.buffCastsDoNotLand = false;
        // Long remaining time so the bot does not recast while we observe the landing.
        w.putEffect(900, 1068, 20 * 60);
        h.run(3_000);
        w.effects.getOrDefault(900, java.util.Set.of()).remove(1068);
        w.effectUntil.getOrDefault(900, java.util.Map.of()).remove(1068);
        final int before = w.partyCasts.size();
        h.run(8_000);
        assertTrue(w.partyCasts.size() > before, "must recast after observed landing then expiry: " + w.partyCasts);
    }

    @Test
    void songsDoNotAutoRenewAtSixtySecondsLeft() {
        final FakeWorld w = waveWorld(107);
        w.addSkill(271, SkillView.Kind.OTHER, 20, 2000);
        final BrainHarness h = harness(w, 81);
        w.setParty(mate(beside(w, 100), 2));
        w.setMp(w.maxMp());
        w.putEffect(900, 271, 60);
        h.run(BasicBrain.WAVE_BUFF_WARN_MS + 6_000);
        assertTrue(w.partyCasts.stream().noneMatch(c -> c.startsWith("271>")),
            "60 s left must not trigger song renew: " + w.partyCasts);
    }

    @Test
    void bdAndSwsDoNotBothClaimGather() {
        final FakeWorld shared = waveWorld(107);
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

    @Test
    void fullyBuffedBdKeepsFightIdAcrossTicks() {
        final FakeWorld w = waveWorld(107);
        w.arenaGo = true;
        w.addSkill(271, SkillView.Kind.OTHER, 20, 2000);
        w.addMob(2, 80, beside(w, 200)); // high HP so the fight lasts across ticks
        final int mobId = w.mobs().values().iterator().next().objectId;
        w.arenaMobs.add(mobId);
        final BrainHarness h = harness(w, 83);
        w.setParty(mate(beside(w, 100), 2));
        w.setMp(w.maxMp());
        w.putEffect(900, 271, 120); // only known dance already on the mate
        h.run(2_000);
        final BasicBrain b = (BasicBrain) h.brain();
        assertTrue(b.fightId() != 0, "should engage: " + h.notes());
        final int id = b.fightId();
        final long since = b.fightSince();
        h.run(3_000);
        assertEquals(id, b.fightId(), "fully buffed BD must keep fightId: " + h.notes());
        assertEquals(since, b.fightSince(), "must not restart via startFight each tick: " + h.notes());
    }

    @Test
    void gatherEndsSoonAfterBothDancersDone() {
        final FakeWorld w = waveWorld(107); // BD owner
        w.addSkill(271, SkillView.Kind.OTHER, 20, 2000);
        final BrainHarness h = harness(w, 84);
        // SWS mate present (typical Defense) — owner must not roll hold merely because they exist
        w.setParty(new PartyMember(901, "SWS", 100, 40, beside(w, 100), 100, 100, 100, false, 0, true, true, false));
        w.setMp(w.maxMp());
        w.putEffect(901, 271, 120); // both dancers done (owner knows only 271; mate already has it)
        final long holdLeft = 3_000;
        w.arenaBuffGather = new org.l2start.bots.arena.ArenaFight.BuffGather(
            FakeWorld.SELF_ID, w.now() - 100, w.now() + holdLeft);
        h.run(holdLeft + 1_500);
        assertTrue((w.arenaBuffGather == null) || (w.arenaBuffGather.holdUntil() <= w.now()),
            "gather must end after both dancers are done, not freeze to 22s: " + w.arenaBuffGather
                + " now=" + w.now());
    }

    @Test
    void botAlreadyInSongRangeDoesNotGatherWalk() {
        final FakeWorld w = waveWorld(2); // warrior DPS
        w.arenaGo = true;
        w.addMob(2, 80, beside(w, 150));
        final int mobId = w.mobs().values().iterator().next().objectId;
        w.arenaMobs.add(mobId);
        final BrainHarness h = harness(w, 86);
        // BD owner within song radius (100 < 900) — must not walk to a gather slot
        final Pos bd = beside(w, 100);
        w.setParty(new PartyMember(901, "BD", 107, 40, bd, 100, 100, 100, false, 0, true, true, false));
        w.setMp(w.maxMp());
        w.arenaBuffGather = new org.l2start.bots.arena.ArenaFight.BuffGather(
            901, w.now() + 5_000, w.now() + 12_000);
        final Pos before = w.pos();
        h.run(2_000);
        // May close on the mob a little; must not trek to a gather slot (~180–260 around BD).
        assertTrue(w.pos().distance2d(before) < 200,
            "in-range bot must not run to gather: moved " + before.distance2d(w.pos()) + " " + h.notes());
        assertFalse(h.notes().toString().contains("gather"), "must not gather-walk: " + h.notes());
        final BasicBrain b = (BasicBrain) h.brain();
        assertTrue(b.fightId() != 0 || h.notes().toString().contains("fight"),
            "in-range bot may keep fighting: " + h.notes());
    }

    @Test
    void songCycleReleasesWhenWaveEnds() {
        final FakeWorld w = waveWorld(107);
        w.addSkill(271, SkillView.Kind.OTHER, 20, 2000);
        final BrainHarness h = harness(w, 87);
        w.setParty(mate(beside(w, 100), 2));
        w.setMp(w.maxMp());
        h.run(800);
        assertTrue(w.arenaBuffGather != null, "cycle started: " + w.arenaBuffGather);
        w.arenaWaveFight = false; // BREAK / WAIT
        // Brain may still be sleeping the warn delay — advance past it so a tick runs.
        h.run(BasicBrain.WAVE_BUFF_WARN_MS + 2_000);
        assertTrue((w.arenaBuffGather == null) || (w.arenaBuffGather.holdUntil() <= w.now()),
            "gather must release when Phase.FIGHT ends: " + w.arenaBuffGather);
        assertTrue(w.partyCasts.stream().noneMatch(c -> c.startsWith("271>")),
            "no dance after wave end: " + w.partyCasts);
    }

    /** Between waves / pre-start (WAIT/BREAK): no songs. */
    private static FakeWorld breakWorld(int classId) {
        final FakeWorld w = baseWorld(classId);
        w.arenaGo = false;
        w.arenaWaveFight = false;
        return w;
    }

    /**
     * Phase.FIGHT: songs/dances allowed. {@code arenaGo} false simulates mid-wave with empty spawns.
     */
    private static FakeWorld waveWorld(int classId) {
        final FakeWorld w = baseWorld(classId);
        w.arenaGo = false;
        w.arenaWaveFight = true;
        return w;
    }

    private static FakeWorld baseWorld(int classId) {
        final FakeWorld w = new FakeWorld(classId, BasicBrainTest.TOWN, false);
        w.teleport(HOLD);
        w.classId = classId;
        w.arenaPve = true;
        w.arenaDefense = true;
        w.arenaGameId = 42;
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

    private static PartyMember player(Pos at, int classId) {
        return new PartyMember(900, "Gleb", classId, 40, at, 0, 100, 100, false, 0, true, false, false);
    }

    private static Pos beside(FakeWorld w, int dx) {
        return new Pos(w.pos().x() + dx, w.pos().y(), 0);
    }
}
