package org.l2start.modules.arena;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Pure rules, coordinates, scaling formulas, bot lineups and progression logic for the five-chapter
 * story campaign "Seven Seals" ("Семь печатей"). Zero Mobius dependencies so unit tests exercise all
 * rules directly.
 *
 * All chapter locations live on geodata regions already deployed on the Arena server:
 * 22_22 (Giran hub), 22_17 (Bandit Stronghold), 18_10 (Catacomb of the Heretic),
 * 24_19 (Aden Coliseum), 25_15 (Four Sepulchers).
 */
final class CampaignRules {
    /** NPC IDs inside arena's reserved 95100-95199 block (95130-95145, clear of Dominion 95122-95127). */
    static final int KEEPER_NPC_ID = 95130;
    static final int PRISONER_NPC_ID = 95131;
    static final int BANDIT_BOSS_ID = 95132;
    static final int BANDIT_MOB_ID = 95133;
    static final int ALTAR_NPC_ID = 95134;
    static final int NECRO_MOB_ID = 95135;
    static final int UNDEAD_MOB_ID = 95136;
    static final int ARCH_NECRO_BOSS_ID = 95137;
    static final int CARAVAN_NPC_ID = 95138;
    static final int AMBUSH_MOB_ID = 95139;
    static final int AMBUSH_BOSS_ID = 95140;
    static final int FORT_GUARD_MOB_ID = 95141;
    static final int CULT_COMMANDER_BOSS_ID = 95142;
    static final int FINAL_BOSS_ID = 95143;
    static final int SEAL_PILLAR_NPC_ID = 95144;
    static final int SEAL_ACOLYTE_MOB_ID = 95145;

    static final int MAX_PARTY_SIZE = 9;
    static final int CHAPTER_COUNT = 5;

    /** Support core priority order for allied bots: Cardinal (Bishop), Spectral Dancer (BD), Sword Muse (SWS), Hierophant (PP). */
    static final int[] SUPPORT_CORE = { 97, 107, 100, 98 };
    /** Summoners are never allowed in Campaign allied or enemy bot rosters. */
    static final Set<Integer> SUMMONERS = Set.of(96, 104, 111);

    /** Non-summoner enemy bot pools for Chapter 4 Assault and Chapter 5 Phase 3. */
    static final int[] ENEMY_ARCHERS = { 92, 102, 109 };
    static final int[] ENEMY_TANKS = { 90, 91, 99, 106 };
    static final int[] ENEMY_MAGES = { 94, 103, 110 };
    static final int[] ENEMY_MELEE = { 88, 89, 93, 108, 113, 114 };

    static final int[] BANDIT_OUTER_DOORS = { 22170001, 22170002 };
    static final int[] BANDIT_INNER_DOORS = { 22170003, 22170004 };
    static final int[] COLISEUM_DOORS = { 24190001, 24190002, 24190003, 24190004 };

    record Pos(int x, int y, int z) {
    }

    record Box(int xMin, int xMax, int yMin, int yMax, int zMin, int zMax) {
        boolean contains(int x, int y, int z) {
            return (x >= xMin) && (x <= xMax) && (y >= yMin) && (y <= yMax) && (z >= zMin) && (z <= zMax);
        }
    }

    enum Chapter {
        BANDIT_LAIR(
            1, "ch1", "22_17", 20, 0, 25_000L, 120_000L,
            new Pos(86276, -19588, -1912),
            new Box(79200, 87200, -20200, -14600, -2400, -1300)
        ),
        CATACOMBS(
            2, "ch2", "18_10", 40, 1, 150_000L, 350_000L,
            new Pos(-44659, -247900, -7870),
            new Box(-45100, -44220, -248250, -246090, -8100, -7650)
        ),
        CARAVAN(
            3, "ch3", "24_19", 52, 2, 450_000L, 800_000L,
            new Pos(147400, 46730, -3400),
            new Box(146400, 152600, 45200, 48250, -3600, -3200)
        ),
        ASSAULT(
            4, "ch4", "22_17", 64, 3, 1_200_000L, 1_800_000L,
            new Pos(86276, -19588, -1912),
            new Box(79200, 87200, -20200, -14600, -2400, -1300)
        ),
        LAST_SEAL(
            5, "ch5", "25_15", 76, 4, 3_000_000L, 4_000_000L,
            new Pos(181700, -85570, -7219),
            new Box(181450, 182650, -86100, -85050, -7400, -7050)
        );

        final int number;
        final String key;
        final String geoRegion;
        final int baseLevel;
        final int grade; // 0=D, 1=C, 2=B, 3=A, 4=S
        final long catchUpAdena;
        final long completionRewardAdena;
        final Pos start;
        final Box bounds;

        Chapter(int number, String key, String geoRegion, int baseLevel, int grade, long catchUpAdena, long completionRewardAdena, Pos start, Box bounds) {
            this.number = number;
            this.key = key;
            this.geoRegion = geoRegion;
            this.baseLevel = baseLevel;
            this.grade = grade;
            this.catchUpAdena = catchUpAdena;
            this.completionRewardAdena = completionRewardAdena;
            this.start = start;
            this.bounds = bounds;
        }

        static Chapter of(int number) {
            for (Chapter c : values()) {
                if (c.number == number) {
                    return c;
                }
            }
            return null;
        }

        int nextUnlocked() {
            return Math.min(CHAPTER_COUNT + 1, number + 1);
        }
    }

    /** Verified walkable objective coordinates for all 5 chapters. */
    static final Pos[] CH1_PRISONERS = {
        new Pos(82950, -16150, -1888),
        new Pos(82200, -15750, -1856),
        new Pos(81344, -15440, -1824)
    };
    static final Pos CH1_OUTER_PACK = new Pos(85420, -18294, -1792);
    static final Pos CH1_YARD_PACK = new Pos(82800, -16000, -1888);
    static final Pos CH1_BOSS = new Pos(80150, -15440, -1800);

    static final Pos[] CH2_ALTARS = {
        new Pos(-44840, -247500, -7870),
        new Pos(-44480, -247100, -7870),
        new Pos(-44659, -246700, -7870)
    };
    static final Pos CH2_BOSS = new Pos(-44659, -246440, -7870);

    static final Pos[] CH3_WAYPOINTS = {
        new Pos(148200, 46690, -3414),
        new Pos(149100, 46670, -3414),
        new Pos(150000, 46670, -3414),
        new Pos(150800, 46690, -3414),
        new Pos(151570, 46730, -3400)
    };

    static final Pos CH4_OUTER_GARRISON = new Pos(85300, -18150, -1792);
    static final Pos CH4_YARD_GARRISON = new Pos(82800, -16000, -1888);
    static final Pos CH4_SANCTUM = new Pos(80150, -15440, -1800);

    static final Pos CH5_BOSS = new Pos(182350, -85570, -7219);
    static final Pos[] CH5_PILLARS = {
        new Pos(182000, -85320, -7219),
        new Pos(182000, -85820, -7219)
    };
    static final Pos[] CH5_CHAMPIONS = {
        new Pos(182200, -85400, -7219),
        new Pos(182200, -85740, -7219)
    };

    enum Verdict {
        OK,
        OFF,
        BAD_CHAPTER,
        NOT_LEADER,
        LOCKED,
        TOO_MANY,
        BUSY,
        NOT_LOBBY,
        SUBCLASS
    }

    record Candidate(String name, boolean inLobby, boolean busy, boolean subclass) {
    }

    private CampaignRules() {
    }

    static int clampPartySize(int configured) {
        return Math.max(1, Math.min(MAX_PARTY_SIZE, configured));
    }

    /** Validate whether a solo player or party leader may launch {@code chapterNumber}. */
    static Verdict canStart(boolean enabled, int chapterNumber, boolean isLeader, int leaderUnlockedChapter, List<Candidate> team) {
        if (!enabled) {
            return Verdict.OFF;
        }
        if (Chapter.of(chapterNumber) == null) {
            return Verdict.BAD_CHAPTER;
        }
        if (!isLeader) {
            return Verdict.NOT_LEADER;
        }
        if (chapterNumber > Math.max(1, leaderUnlockedChapter)) {
            return Verdict.LOCKED;
        }
        if ((team == null) || team.isEmpty() || (team.size() > MAX_PARTY_SIZE)) {
            return Verdict.TOO_MANY;
        }
        for (Candidate c : team) {
            if (c.busy()) {
                return Verdict.BUSY;
            }
            if (!c.inLobby()) {
                return Verdict.NOT_LOBBY;
            }
            if (c.subclass()) {
                return Verdict.SUBCLASS;
            }
        }
        return Verdict.OK;
    }

    /**
     * Scales monster level to the party's average level while keeping it anchored in the chapter's band.
     * Bosses are +2 levels above chapter mobs (capped at 80).
     */
    static int mobLevel(Chapter chapter, int partyAvgLevel, boolean isBoss) {
        final int minLv = Math.max(18, chapter.baseLevel - 2);
        final int maxLv = Math.min(80, chapter.baseLevel + 8);
        final int clamped = Math.max(minLv, Math.min(maxLv, partyAvgLevel));
        return Math.min(80, clamped + (isBoss ? 2 : 0));
    }

    /**
     * Scales mob pack counts cleanly with total group size (live players + allied bots, 1..9).
     * Solo (1) gets baseCount; larger groups scale up smoothly without flooding memory/pathfinder.
     */
    static int mobCount(int baseCount, int groupSize) {
        if (baseCount <= 0) {
            return 0;
        }
        final int g = Math.max(1, Math.min(MAX_PARTY_SIZE, groupSize));
        final double factor = 1.0 + ((g - 1) * 0.18);
        return Math.max(1, Math.min(14, (int) Math.round(baseCount * factor)));
    }

    /**
     * HP multiplier by group size so solo play without bots is genuinely winnable while full parties
     * still have engaging fights.
     */
    static double hpMultiplier(int groupSize, boolean isBoss) {
        final int g = Math.max(1, Math.min(MAX_PARTY_SIZE, groupSize));
        if (isBoss) {
            return 0.55 + ((g - 1) * 0.22);
        }
        return 0.65 + ((g - 1) * 0.15);
    }

    /** Scaled breakable gate HP for Chapter 4 Assault (solos can breach in ~1 min, parties in ~1-2 min). */
    static int gateHp(int groupSize, boolean inner) {
        final int g = Math.max(1, Math.min(MAX_PARTY_SIZE, groupSize));
        final int base = inner ? 42_000 : 30_000;
        return base + ((g - 1) * (inner ? 10_000 : 7_500));
    }

    /**
     * Allied bot class lineup for empty party seats. Guarantees Cardinal (Bishop), BD, SWS, PP first
     * so party heals and buffs work via BasicBrain; fills remaining seats with non-summoner DPS.
     */
    static List<Integer> alliedBots(int slots, List<Integer> dpsPool, Random rnd) {
        final List<Integer> out = new ArrayList<>();
        if (slots <= 0) {
            return out;
        }
        final int support = Math.min(slots, SUPPORT_CORE.length);
        for (int i = 0; i < support; i++) {
            out.add(SUPPORT_CORE[i]);
        }
        final List<Integer> clean = new ArrayList<>();
        if (dpsPool != null) {
            for (int id : dpsPool) {
                if (!SUMMONERS.contains(id) && !isSupport(id)) {
                    clean.add(id);
                }
            }
        }
        while (out.size() < slots) {
            if (clean.isEmpty()) {
                out.add(ENEMY_MELEE[out.size() % ENEMY_MELEE.length]);
            } else {
                out.add(clean.get(rnd.nextInt(clean.size())));
            }
        }
        return out;
    }

    static boolean isSupport(int classId) {
        for (int id : SUPPORT_CORE) {
            if (id == classId) {
                return true;
            }
        }
        return false;
    }

    static boolean isSummoner(int classId) {
        return SUMMONERS.contains(classId);
    }

    /**
     * Enemy bot squads for Chapter 4 Assault (stages 1..3) and Chapter 5 Phase 3 (Corrupted Champions).
     * Strictly non-summoner classes. Scales count with group size (2..5 bots).
     */
    static List<Integer> enemyBots(Chapter chapter, int stage, int groupSize) {
        final int g = Math.max(1, Math.min(MAX_PARTY_SIZE, groupSize));
        final int count = Math.max(2, Math.min(5, 1 + ((g + 1) / 2)));
        final List<Integer> out = new ArrayList<>(count);
        if (chapter == Chapter.ASSAULT) {
            final int[] template = switch (stage) {
                case 1 -> new int[] { 92, 102, 90, 94, 109 };      // Outer gate: archers + tank + mage
                case 2 -> new int[] { 90, 91, 93, 94, 102 };       // Courtyard: tanks + dagger + mage + archer
                default -> new int[] { 88, 94, 103, 90, 108 };     // Sanctum elite guard
            };
            for (int i = 0; i < count; i++) {
                out.add(template[i % template.length]);
            }
        } else if (chapter == Chapter.LAST_SEAL) {
            final int[] template = { 88, 103, 92, 93, 90 };
            for (int i = 0; i < Math.min(4, count); i++) {
                out.add(template[i % template.length]);
            }
        }
        return out;
    }

    /**
     * True when a friend joining {@code targetChapter} is behind in progress or level and should
     * automatically receive {@code targetChapter}'s base level and grade gear.
     */
    static boolean catchUpNeeded(boolean hasProfile, int savedLevel, Chapter targetChapter) {
        if (targetChapter == null) {
            return false;
        }
        return !hasProfile || (savedLevel < targetChapter.baseLevel);
    }

    /** Chapter 5 Final Boss phase (1..4) from current HP percentage (0..100). */
    static int bossPhase(int hpPercent) {
        if (hpPercent > 75) {
            return 1;
        }
        if (hpPercent > 50) {
            return 2;
        }
        if (hpPercent > 25) {
            return 3;
        }
        return 4;
    }

    /** Grade index (0=D, 1=C, 2=B, 3=A, 4=S) for a character level. */
    static int gradeForLevel(int level) {
        if (level >= 76) {
            return 4;
        }
        if (level >= 61) {
            return 3;
        }
        if (level >= 52) {
            return 2;
        }
        if (level >= 40) {
            return 1;
        }
        return 0;
    }

    enum WeaponStyle {
        SWORD,
        DUAL,
        BOW,
        DAGGER,
        MAGE
    }

    /** Class-aware weapon/armor style for bots and catch-up kits (BD/SWS need DUAL for dances/songs; archers need BOW + arrows). */
    static WeaponStyle weaponStyle(int classId, boolean isMage) {
        if (isMage) {
            return WeaponStyle.MAGE;
        }
        return switch (classId) {
            case 100, 107, 21, 34 -> WeaponStyle.DUAL;                       // SWS, BD, Swordsinger, Bladedancer
            case 92, 102, 109, 9, 24, 37, 7, 22, 35 -> WeaponStyle.BOW;      // Archers (1st/2nd/3rd prof)
            case 93, 101, 108, 8, 23, 36 -> WeaponStyle.DAGGER;              // Daggers (2nd/3rd prof)
            default -> WeaponStyle.SWORD;
        };
    }

    /** Chapter-scaled base EXP per kill (before CampaignExpRate and party split) so Ch1..Ch5 progress 20 -> 40 -> 52 -> 64 -> 76 -> 80. */
    static long mobBaseExp(Chapter chapter, boolean isBoss) {
        if (chapter == null) {
            return 800L;
        }
        final long base = switch (chapter) {
            case BANDIT_LAIR -> 4_500L;
            case CATACOMBS -> 14_000L;
            case CARAVAN -> 35_000L;
            case ASSAULT -> 120_000L;
            case LAST_SEAL -> 220_000L;
        };
        return isBoss ? (base * 5L) : base;
    }

    /** Chapter-scaled base SP per kill. */
    static long mobBaseSp(Chapter chapter, boolean isBoss) {
        return Math.max(100L, mobBaseExp(chapter, isBoss) / 10L);
    }

    /** True when at least one real player is in the chapter and every real player is dead simultaneously. */
    static boolean isFullPartyWipe(int onlineRealPlayers, int aliveRealPlayers) {
        return (onlineRealPlayers > 0) && (aliveRealPlayers <= 0);
    }

    // Bandit Stronghold gate lines (Doors.xml nodes). Outer: start / bridge side is negative, courtyard positive.
    // Inner: courtyard side is negative (x > 80818), sanctum side positive (x < 80818).
    private static final int[] OUTER_GATE_LINE = { 85206, -18466, 85633, -18118 };
    private static final int INNER_GATE_X = 80818;

    private static double outerGateSide(int x, int y) {
        final int[] l = OUTER_GATE_LINE;
        return ((double) (l[2] - l[0]) * (y - l[1])) - ((double) (l[3] - l[1]) * (x - l[0]));
    }

    /**
     * Chapter 4: true when (x, y) is behind a gate that is still closed, i.e. an allied bot in front of that gate cannot
     * reach it. Such targets are left out of the bot hunt until the gate is broken; the closed gate itself is the target.
     */
    static boolean behindClosedGate(boolean outerBreached, boolean innerBreached, int x, int y) {
        if (!outerBreached) {
            return outerGateSide(x, y) > 0;
        }
        if (!innerBreached) {
            return x < INNER_GATE_X;
        }
        return false;
    }

    /** Chapter completion adena reward scaled by CampaignAdenaRate (%). */
    static long completionReward(Chapter chapter, int adenaRatePercent) {
        if ((chapter == null) || (adenaRatePercent <= 0)) {
            return 0L;
        }
        return (chapter.completionRewardAdena * adenaRatePercent) / 100L;
    }
}
