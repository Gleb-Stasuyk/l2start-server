package org.l2start.bots.brain.basic;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.l2start.bots.api.Pos;
import org.l2start.bots.api.SkillView;
import org.l2start.bots.testkit.BrainHarness;
import org.l2start.bots.testkit.FakeWorld;

/** Defense healers/buffers: undead nukes only, never Wind Strike or auto-attack on living monsters. */
class DefenseSupportCombatTest {
    private static final Pos HOLD = new Pos(BasicBrainTest.TOWN.x() + 8_000, BasicBrainTest.TOWN.y(), 0);

    @Test
    void cardinalDoesNotCastWindStrikeOrAutoAttackLiving() {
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
        w.addSkill(1011, SkillView.Kind.OTHER, 20, 2000); // Heal
        w.addSkill(BasicBrain.MIGHT_OF_HEAVEN, SkillView.Kind.NUKE, 8, 2000);
        final FakeWorld.Mob living = w.addMob(2, 20, new Pos(HOLD.x() + 200, HOLD.y(), 0));
        living.undead = false;
        w.arenaMobs.add(living.objectId);
        final BasicBrain b = new BasicBrain(1, BasicBrainTest.zones(), BasicBrainTest.VILLAGES, new MobClaims());
        final BrainHarness h = new BrainHarness(b, BasicBrainTest.info(false), w, 81);
        h.run(6_000);
        assertFalse(w.casts.stream().anyMatch(c -> c.startsWith(BasicBrain.WIND_STRIKE + "->")),
            "Cardinal must not Wind Strike: " + w.casts + " " + h.notes());
        assertFalse(w.casts.stream().anyMatch(c -> c.startsWith(BasicBrain.MIGHT_OF_HEAVEN + "->")),
            "holy nuke must not hit living: " + w.casts);
        assertFalse(h.act().calls().stream().anyMatch(c -> c.action().equals("attack")),
            "Defense support must not auto-attack living: " + h.act().calls() + " " + h.notes());
    }

    @Test
    void cardinalNukesUndeadWithMightOfHeavenNotAutoAttack() {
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
        w.addSkill(BasicBrain.MIGHT_OF_HEAVEN, SkillView.Kind.NUKE, 8, 1500);
        w.addSkill(BasicBrain.TURN_UNDEAD, SkillView.Kind.OTHER, 5, 8000);
        final FakeWorld.Mob undead = w.addMob(3, 20, new Pos(HOLD.x() + 180, HOLD.y(), 0));
        undead.undead = true;
        w.arenaMobs.add(undead.objectId);
        final BasicBrain b = new BasicBrain(1, BasicBrainTest.zones(), BasicBrainTest.VILLAGES, new MobClaims());
        final BrainHarness h = new BrainHarness(b, BasicBrainTest.info(false), w, 81);
        h.run(8_000);
        assertTrue(w.casts.stream().anyMatch(c -> c.startsWith(BasicBrain.MIGHT_OF_HEAVEN + "->") || c.startsWith(BasicBrain.TURN_UNDEAD + "->")),
            "must cast anti-undead on undead: " + w.casts + " " + h.notes());
        assertFalse(w.casts.stream().anyMatch(c -> c.startsWith(BasicBrain.WIND_STRIKE + "->")),
            "no Wind Strike: " + w.casts);
        assertFalse(h.act().calls().stream().anyMatch(c -> c.action().equals("attack")),
            "no auto-attack even on undead: " + h.act().calls());
    }

    @Test
    void defenseUndeadSkillIds() {
        assertTrue(BasicBrain.defenseUndeadSkill(BasicBrain.TURN_UNDEAD));
        assertTrue(BasicBrain.defenseUndeadSkill(BasicBrain.MIGHT_OF_HEAVEN));
        assertTrue(BasicBrain.defenseUndeadSkill(BasicBrain.DISRUPT_UNDEAD));
        assertFalse(BasicBrain.defenseUndeadSkill(BasicBrain.WIND_STRIKE));
        assertFalse(BasicBrain.defenseUndeadSkill(1147)); // Vampiric Touch
    }
}
