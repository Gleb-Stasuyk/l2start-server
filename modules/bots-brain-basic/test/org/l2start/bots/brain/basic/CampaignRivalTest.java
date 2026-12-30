package org.l2start.bots.brain.basic;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

import org.junit.jupiter.api.Test;
import org.l2start.bots.api.Pos;
import org.l2start.bots.testkit.BrainHarness;
import org.l2start.bots.testkit.FakeWorld;

/**
 * Campaign: an allied bot marked PvE hunts monsters and fights listed enemy bots at the same time. While a monster is
 * alive it still turns on an enemy bot that is hitting it, and without listed rivals (Defense / Dominion) it keeps hunting.
 */
class CampaignRivalTest {
    private static final Pos SPOT = new Pos(BasicBrainTest.TOWN.x() + 8_000, BasicBrainTest.TOWN.y(), 0);

    @Test
    void alliedBotAnswersEnemyBotWhileMonstersRemain() {
        final FakeWorld w = goWorld();
        final FakeWorld.Mob mob = w.addMob(20001, 40, new Pos(SPOT.x() + 120, SPOT.y(), 0));
        final FakeWorld.Mob rival = w.addMob(20002, 40, new Pos(SPOT.x() - 150, SPOT.y(), 0));
        w.arenaMobs.add(mob.objectId);
        w.arenaRivals.add(rival.objectId);
        rival.targetId = FakeWorld.SELF_ID; // the enemy bot is hitting this allied bot
        final BrainHarness h = harness(w);
        h.run(4_000);
        assertEquals(rival.objectId, w.view().self().targetId(), "allied bot fights the enemy bot attacking it: " + h.notes());
    }

    @Test
    void alliedBotHuntsMonstersWhenNoRivalAttacks() {
        final FakeWorld w = goWorld();
        final FakeWorld.Mob mob = w.addMob(20001, 40, new Pos(SPOT.x() + 120, SPOT.y(), 0));
        final FakeWorld.Mob rival = w.addMob(20002, 40, new Pos(SPOT.x() - 600, SPOT.y(), 0));
        w.arenaMobs.add(mob.objectId);
        w.arenaRivals.add(rival.objectId);
        final BrainHarness h = harness(w);
        h.run(4_000);
        assertEquals(mob.objectId, w.view().self().targetId(), "nearer monster stays the target: " + h.notes());
    }

    @Test
    void alliedBotFightsRivalWhenNoMonstersLeft() {
        final FakeWorld w = goWorld();
        final FakeWorld.Mob rival = w.addMob(20002, 40, new Pos(SPOT.x() - 150, SPOT.y(), 0));
        w.arenaRivals.add(rival.objectId);
        final BrainHarness h = harness(w);
        h.run(4_000);
        assertEquals(rival.objectId, w.view().self().targetId(), "enemy bot is hunted when no monsters remain: " + h.notes());
    }

    @Test
    void unlistedEnemyIsIgnoredLikeOtherModes() {
        final FakeWorld w = goWorld();
        final FakeWorld.Mob mob = w.addMob(20001, 40, new Pos(SPOT.x() + 120, SPOT.y(), 0));
        final FakeWorld.Mob other = w.addMob(20002, 40, new Pos(SPOT.x() - 150, SPOT.y(), 0));
        w.arenaMobs.add(mob.objectId);
        other.targetId = FakeWorld.SELF_ID;
        final BrainHarness h = harness(w);
        h.run(4_000);
        assertEquals(mob.objectId, w.view().self().targetId(), "Defense / Dominion: only listed wave monsters: " + h.notes());
        assertNotEquals(other.objectId, w.view().self().targetId());
    }

    private static FakeWorld goWorld() {
        final FakeWorld w = new FakeWorld(0, BasicBrainTest.TOWN, false);
        w.teleport(SPOT);
        w.arenaPve = true;
        w.arenaGo = true;
        w.setPeace(false);
        w.setLevel(40);
        return w;
    }

    private static BrainHarness harness(FakeWorld w) {
        final BasicBrain b = new BasicBrain(1, BasicBrainTest.zones(), BasicBrainTest.VILLAGES, new MobClaims());
        return new BrainHarness(b, BasicBrainTest.info(false), w, 7);
    }
}
