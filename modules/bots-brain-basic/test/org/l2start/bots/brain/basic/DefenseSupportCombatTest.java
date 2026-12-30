package org.l2start.bots.brain.basic;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.l2start.bots.api.Pos;
import org.l2start.bots.api.SkillView;
import org.l2start.bots.testkit.BrainHarness;
import org.l2start.bots.testkit.FakeWorld;

/** Defense healers/buffers must not cast Wind Strike. */
class DefenseSupportCombatTest {
    private static final Pos HOLD = new Pos(BasicBrainTest.TOWN.x() + 8_000, BasicBrainTest.TOWN.y(), 0);

    @Test
    void cardinalDoesNotCastWindStrikeInWaveFight() {
        final FakeWorld w = new FakeWorld(97, BasicBrainTest.TOWN, true);
        w.teleport(HOLD);
        w.classId = 97;
        w.arenaPve = true;
        w.arenaDefense = true;
        w.arenaGameId = 1;
        w.arenaGo = true;
        w.setPeace(false);
        w.setLevel(40);
        w.setMp(w.maxMp());
        w.addSkill(BasicBrain.WIND_STRIKE, SkillView.Kind.NUKE, 18, 1000);
        w.addSkill(1011, SkillView.Kind.OTHER, 20, 2000); // Heal (kind OTHER in the API)
        final FakeWorld.Mob mob = w.addMob(2, 20, new Pos(HOLD.x() + 200, HOLD.y(), 0));
        w.arenaMobs.add(mob.objectId);
        final BasicBrain b = new BasicBrain(1, BasicBrainTest.zones(), BasicBrainTest.VILLAGES, new MobClaims());
        final BrainHarness h = new BrainHarness(b, BasicBrainTest.info(false), w, 81);
        h.run(6_000);
        assertFalse(w.casts.stream().anyMatch(c -> c.startsWith(BasicBrain.WIND_STRIKE + "->")),
            "Cardinal must not Wind Strike: " + w.casts + " " + h.notes());
        assertTrue(h.act().calls().stream().anyMatch(c -> c.action().equals("attack"))
                || w.casts.stream().anyMatch(c -> c.startsWith("1011->")),
            "may auto-attack or heal, just not Wind Strike: " + h.notes() + " " + w.casts);
    }
}
