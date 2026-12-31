package org.l2start.modules.arena;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Defense stage 4, pure data: what the fortress shops sell, what it costs, which class a player may take next,
 * and who may drink a potion. The NPCs and the inventory live in {@link ArenaDefense}.
 */
final class DefenseShop {
    enum Kind {
        ARMOR,
        WEAPON,
        JEWEL,
        SHOT,
        ARROW,
        POTION,
        SCROLL
    }

    /** Blessed enchant scroll. Stock rules: the item does not break, the enchant falls to 0. */
    static final int BLESSED = 1;
    /** Armor enchant scroll. Weapon scrolls leave this clear. */
    static final int ARMOR_SCROLL = 2;

    private static final String[] GROUP = { "", "heavy", "light", "robe" };

    record Offer(int itemId, int grade, Kind kind, int flags, String group) {
    }

    record Prices(int[] armor, int[] weapon, int[] jewel, int[] shot, int[] potion, int[] scroll, int[] scrollArmor, int blessedMul) {
    }

    /**
     * item, grade (D=0 .. S=4, or the potion row), kind, flags, group (0 none, 1 heavy, 2 light, 3 robe).
     * One set of each grade. Weapons are the top of the grade, with a special ability where Interlude has one.
     */
    private static final int[][] RAW = {
            // D armor
            { 58, 0, 0, 0, 1 }, { 47, 0, 0, 0, 1 }, { 59, 0, 0, 0, 1 }, { 628, 0, 0, 0, 1 },
            { 395, 0, 0, 0, 2 }, { 2424, 0, 0, 0, 2 }, { 417, 0, 0, 0, 2 },
            { 437, 0, 0, 0, 3 }, { 2450, 0, 0, 0, 3 }, { 470, 0, 0, 0, 3 },
            // C armor
            { 356, 1, 0, 0, 1 }, { 2414, 1, 0, 0, 1 }, { 2497, 1, 0, 0, 1 },
            { 401, 1, 0, 0, 2 }, { 2437, 1, 0, 0, 2 },
            { 442, 1, 0, 0, 3 }, { 2463, 1, 0, 0, 3 }, { 473, 1, 0, 0, 3 },
            // B armor, Doom and Zubei. Shared helms are listed for each page.
            { 2381, 2, 0, 0, 1 }, { 5738, 2, 0, 0, 1 }, { 5722, 2, 0, 0, 1 }, { 2417, 2, 0, 0, 1 }, { 110, 2, 0, 0, 1 },
            { 357, 2, 0, 0, 1 }, { 5726, 2, 0, 0, 1 }, { 5710, 2, 0, 0, 1 }, { 503, 2, 0, 0, 1 }, { 383, 2, 0, 0, 1 },
            { 2392, 2, 0, 0, 2 }, { 5739, 2, 0, 0, 2 }, { 5723, 2, 0, 0, 2 }, { 2417, 2, 0, 0, 2 },
            { 2384, 2, 0, 0, 2 }, { 5727, 2, 0, 0, 2 }, { 5711, 2, 0, 0, 2 }, { 503, 2, 0, 0, 2 }, { 2388, 2, 0, 0, 2 },
            { 2399, 2, 0, 0, 3 }, { 5740, 2, 0, 0, 3 }, { 5724, 2, 0, 0, 3 }, { 2417, 2, 0, 0, 3 }, { 2404, 2, 0, 0, 3 },
            { 2397, 2, 0, 0, 3 }, { 5728, 2, 0, 0, 3 }, { 5712, 2, 0, 0, 3 }, { 503, 2, 0, 0, 3 }, { 2402, 2, 0, 0, 3 },
            // A armor: Nightmare, Majestic, Dark Crystal
            { 374, 3, 0, 0, 1 }, { 5783, 3, 0, 0, 1 }, { 5771, 3, 0, 0, 1 }, { 2418, 3, 0, 0, 1 }, { 2498, 3, 0, 0, 1 },
            { 2383, 3, 0, 0, 1 }, { 5786, 3, 0, 0, 1 }, { 5774, 3, 0, 0, 1 }, { 2419, 3, 0, 0, 1 },
            { 365, 3, 0, 0, 1 }, { 5777, 3, 0, 0, 1 }, { 5765, 3, 0, 0, 1 }, { 512, 3, 0, 0, 1 }, { 388, 3, 0, 0, 1 }, { 641, 3, 0, 0, 1 },
            { 2394, 3, 0, 0, 2 }, { 5784, 3, 0, 0, 2 }, { 5772, 3, 0, 0, 2 }, { 2418, 3, 0, 0, 2 },
            { 2395, 3, 0, 0, 2 }, { 5787, 3, 0, 0, 2 }, { 5775, 3, 0, 0, 2 }, { 2419, 3, 0, 0, 2 },
            { 2385, 3, 0, 0, 2 }, { 5778, 3, 0, 0, 2 }, { 5766, 3, 0, 0, 2 }, { 512, 3, 0, 0, 2 }, { 2389, 3, 0, 0, 2 },
            { 2408, 3, 0, 0, 3 }, { 5785, 3, 0, 0, 3 }, { 5773, 3, 0, 0, 3 }, { 2418, 3, 0, 0, 3 },
            { 2409, 3, 0, 0, 3 }, { 5788, 3, 0, 0, 3 }, { 5776, 3, 0, 0, 3 }, { 2419, 3, 0, 0, 3 },
            { 2407, 3, 0, 0, 3 }, { 5779, 3, 0, 0, 3 }, { 5767, 3, 0, 0, 3 }, { 512, 3, 0, 0, 3 },
            // S armor
            { 6373, 4, 0, 0, 1 }, { 6374, 4, 0, 0, 1 }, { 6375, 4, 0, 0, 1 }, { 6376, 4, 0, 0, 1 }, { 6378, 4, 0, 0, 1 }, { 6377, 4, 0, 0, 1 },
            { 6379, 4, 0, 0, 2 }, { 6380, 4, 0, 0, 2 }, { 6381, 4, 0, 0, 2 }, { 6382, 4, 0, 0, 2 },
            { 6383, 4, 0, 0, 3 }, { 6384, 4, 0, 0, 3 }, { 6385, 4, 0, 0, 3 }, { 6386, 4, 0, 0, 3 },
            // D weapons, no special ability on this grade
            { 2499, 0, 1, 0, 0 }, { 70, 0, 1, 0, 0 }, { 159, 0, 1, 0, 0 }, { 7896, 0, 1, 0, 0 }, { 280, 0, 1, 0, 0 },
            { 225, 0, 1, 0, 0 }, { 2529, 0, 1, 0, 0 }, { 262, 0, 1, 0, 0 }, { 187, 0, 1, 0, 0 }, { 297, 0, 1, 0, 0 },
            // C weapons with a special ability, plus a dual sword
            { 6309, 1, 1, 0, 0 }, { 6349, 1, 1, 0, 0 }, { 6358, 1, 1, 0, 0 }, { 4822, 1, 1, 0, 0 }, { 7719, 1, 1, 0, 0 },
            { 7716, 1, 1, 0, 0 }, { 6313, 1, 1, 0, 0 }, { 6310, 1, 1, 0, 0 }, { 4745, 1, 1, 0, 0 }, { 4800, 1, 1, 0, 0 },
            { 4731, 1, 1, 0, 0 }, { 2572, 1, 1, 0, 0 },
            // B
            { 4719, 2, 1, 0, 0 }, { 4725, 2, 1, 0, 0 }, { 6359, 2, 1, 0, 0 }, { 4778, 2, 1, 0, 0 }, { 4828, 2, 1, 0, 0 },
            { 4859, 2, 1, 0, 0 }, { 4755, 2, 1, 0, 0 }, { 4900, 2, 1, 0, 0 }, { 7722, 2, 1, 0, 0 }, { 8117, 2, 1, 0, 0 },
            { 4801, 2, 1, 0, 0 }, { 4804, 2, 1, 0, 0 }, { 4748, 2, 1, 0, 0 }, { 2626, 2, 1, 0, 0 },
            // A, classic Interlude
            { 5636, 3, 1, 0, 0 }, { 5644, 3, 1, 0, 0 }, { 5647, 3, 1, 0, 0 }, { 4784, 3, 1, 0, 0 }, { 5618, 3, 1, 0, 0 },
            { 5611, 3, 1, 0, 0 }, { 4832, 3, 1, 0, 0 }, { 5626, 3, 1, 0, 0 }, { 5640, 3, 1, 0, 0 }, { 5643, 3, 1, 0, 0 },
            { 5607, 3, 1, 0, 0 }, { 5598, 3, 1, 0, 0 }, { 5602, 3, 1, 0, 0 }, { 4809, 3, 1, 0, 0 }, { 5625, 3, 1, 0, 0 },
            { 5633, 3, 1, 0, 0 }, { 8938, 3, 1, 0, 0 },
            // S, the arena special-ability set plus the dual sword
            { 6581, 4, 1, 0, 0 }, { 6582, 4, 1, 0, 0 }, { 6583, 4, 1, 0, 0 }, { 6584, 4, 1, 0, 0 }, { 6585, 4, 1, 0, 0 },
            { 6580, 4, 1, 0, 0 }, { 6605, 4, 1, 0, 0 }, { 6607, 4, 1, 0, 0 }, { 6601, 4, 1, 0, 0 }, { 6599, 4, 1, 0, 0 },
            { 6600, 4, 1, 0, 0 }, { 6590, 4, 1, 0, 0 }, { 6592, 4, 1, 0, 0 }, { 6591, 4, 1, 0, 0 }, { 7576, 4, 1, 0, 0 },
            { 7577, 4, 1, 0, 0 }, { 7578, 4, 1, 0, 0 }, { 6597, 4, 1, 0, 0 }, { 6598, 4, 1, 0, 0 }, { 6602, 4, 1, 0, 0 },
            { 6604, 4, 1, 0, 0 }, { 6603, 4, 1, 0, 0 }, { 6587, 4, 1, 0, 0 }, { 6588, 4, 1, 0, 0 }, { 6608, 4, 1, 0, 0 },
            { 6610, 4, 1, 0, 0 },
            // jewelry by real crystal grade: Elven D, Blessed C, Black Ore B, Majestic A, Tateossian S
            { 850, 0, 2, 0, 0 }, { 881, 0, 2, 0, 0 }, { 913, 0, 2, 0, 0 },
            { 857, 1, 2, 0, 0 }, { 888, 1, 2, 0, 0 }, { 919, 1, 2, 0, 0 },
            { 864, 2, 2, 0, 0 }, { 895, 2, 2, 0, 0 }, { 926, 2, 2, 0, 0 },
            { 862, 3, 2, 0, 0 }, { 893, 3, 2, 0, 0 }, { 924, 3, 2, 0, 0 },
            { 858, 4, 2, 0, 0 }, { 889, 4, 2, 0, 0 }, { 920, 4, 2, 0, 0 },
            // shots and arrows, D through S
            { 1463, 0, 3, 0, 0 }, { 1464, 1, 3, 0, 0 }, { 1465, 2, 3, 0, 0 }, { 1466, 3, 3, 0, 0 }, { 1467, 4, 3, 0, 0 },
            { 3948, 0, 3, 0, 0 }, { 3949, 1, 3, 0, 0 }, { 3950, 2, 3, 0, 0 }, { 3951, 3, 3, 0, 0 }, { 3952, 4, 3, 0, 0 },
            { 1341, 0, 4, 0, 0 }, { 1342, 1, 4, 0, 0 }, { 1343, 2, 4, 0, 0 }, { 1344, 3, 4, 0, 0 }, { 1345, 4, 4, 0, 0 },
            // potions: healing, greater, quick, mana drug, mana potion. No elixirs.
            { 1061, 0, 5, 0, 0 }, { 1539, 1, 5, 0, 0 }, { 1540, 2, 5, 0, 0 }, { 726, 3, 5, 0, 0 }, { 728, 4, 5, 0, 0 }, { 5591, 5, 5, 0, 0 }, { 5592, 6, 5, 0, 0 },
            // normal scrolls, then blessed (flag 1). Armor scrolls also have flag 2.
            { 955, 0, 6, 0, 0 }, { 951, 1, 6, 0, 0 }, { 947, 2, 6, 0, 0 }, { 729, 3, 6, 0, 0 }, { 959, 4, 6, 0, 0 },
            { 956, 0, 6, 2, 0 }, { 952, 1, 6, 2, 0 }, { 948, 2, 6, 2, 0 }, { 730, 3, 6, 2, 0 }, { 960, 4, 6, 2, 0 },
            { 6575, 0, 6, 1, 0 }, { 6573, 1, 6, 1, 0 }, { 6571, 2, 6, 1, 0 }, { 6569, 3, 6, 1, 0 }, { 6577, 4, 6, 1, 0 },
            { 6576, 0, 6, 3, 0 }, { 6574, 1, 6, 3, 0 }, { 6572, 2, 6, 3, 0 }, { 6570, 3, 6, 3, 0 }, { 6578, 4, 6, 3, 0 },
    };

    /** parent class, child class, level required. The child is always the next step of the same race. */
    private static final int[][] EDGES = {
            { 0, 1, 20 }, { 0, 4, 20 }, { 0, 7, 20 }, { 1, 2, 40 }, { 1, 3, 40 }, { 4, 5, 40 }, { 4, 6, 40 }, { 7, 8, 40 }, { 7, 9, 40 },
            { 2, 88, 76 }, { 3, 89, 76 }, { 5, 90, 76 }, { 6, 91, 76 }, { 8, 93, 76 }, { 9, 92, 76 },
            { 10, 11, 20 }, { 10, 15, 20 }, { 11, 12, 40 }, { 11, 13, 40 }, { 11, 14, 40 }, { 15, 16, 40 }, { 15, 17, 40 },
            { 12, 94, 76 }, { 13, 95, 76 }, { 14, 96, 76 }, { 16, 97, 76 }, { 17, 98, 76 },
            { 18, 19, 20 }, { 18, 22, 20 }, { 19, 20, 40 }, { 19, 21, 40 }, { 22, 23, 40 }, { 22, 24, 40 },
            { 20, 99, 76 }, { 21, 100, 76 }, { 23, 101, 76 }, { 24, 102, 76 },
            { 25, 26, 20 }, { 25, 29, 20 }, { 26, 27, 40 }, { 26, 28, 40 }, { 29, 30, 40 },
            { 27, 103, 76 }, { 28, 104, 76 }, { 30, 105, 76 },
            { 31, 32, 20 }, { 31, 35, 20 }, { 32, 33, 40 }, { 32, 34, 40 }, { 35, 36, 40 }, { 35, 37, 40 },
            { 33, 106, 76 }, { 34, 107, 76 }, { 36, 108, 76 }, { 37, 109, 76 },
            { 38, 39, 20 }, { 38, 42, 20 }, { 39, 40, 40 }, { 39, 41, 40 }, { 42, 43, 40 },
            { 40, 110, 76 }, { 41, 111, 76 }, { 43, 112, 76 },
            { 44, 45, 20 }, { 44, 47, 20 }, { 45, 46, 40 }, { 47, 48, 40 }, { 46, 113, 76 }, { 48, 114, 76 },
            { 49, 50, 20 }, { 50, 51, 40 }, { 50, 52, 40 }, { 51, 115, 76 }, { 52, 116, 76 },
            { 53, 54, 20 }, { 53, 56, 20 }, { 54, 55, 40 }, { 56, 57, 40 }, { 55, 117, 76 }, { 57, 118, 76 },
    };

    private static final List<Offer> ALL = new ArrayList<>();
    private static final Map<Integer, Offer> BY_ID = new HashMap<>();
    private static final Map<Integer, String> NAMES = new HashMap<>();

    static {
        for (int[] row : RAW) {
            final Offer o = new Offer(row[0], row[1], Kind.values()[row[2]], row[3], GROUP[row[4]]);
            ALL.add(o);
            BY_ID.putIfAbsent(o.itemId, o);
        }
        for (String row : """
                0 Воин
                1 Воитель
                2 Гладиатор
                3 Копейщик
                4 Рыцарь
                5 Паладин
                6 Мститель
                7 Разбойник
                8 Искатель сокровищ
                9 Стрелок
                10 Мистик
                11 Маг
                12 Волшебник
                13 Некромант
                14 Колдун
                15 Клерик
                16 Епископ
                17 Проповедник
                18 Светлый воин
                19 Светлый рыцарь
                20 Рыцарь Евы
                21 Певец
                22 Разведчик
                23 Следопыт
                24 Серебряный рейнджер
                25 Светлый мистик
                26 Светлый маг
                27 Певец заклинаний
                28 Последователь стихий
                29 Оракул Евы
                30 Мудрец Евы
                31 Темный воин
                32 Темный рыцарь
                33 Рыцарь Шилен
                34 Танцор
                35 Ассасин
                36 Странник бездны
                37 Призрачный рейнджер
                38 Темный мистик
                39 Темный маг
                40 Заклинатель
                41 Призрачный призыватель
                42 Оракул Шилен
                43 Мудрец Шилен
                44 Орк-боец
                45 Налетчик
                46 Разрушитель
                47 Монах
                48 Отшельник
                49 Орк-мистик
                50 Шаман
                51 Верховный шаман
                52 Вестник войны
                53 Подмастерье
                54 Собиратель
                55 Охотник за наградой
                56 Ремесленник
                57 Кузнец
                88 Дуэлист
                89 Полководец
                90 Рыцарь Феникса
                91 Рыцарь Ада
                92 Снайпер
                93 Авантюрист
                94 Архимаг
                95 Пожиратель душ
                96 Чернокнижник
                97 Кардинал
                98 Апостол
                99 Храмовник Евы
                100 Виртуоз
                101 Странник ветра
                102 Страж луны
                103 Магистр магии
                104 Мастер стихий
                105 Жрец Евы
                106 Храмовник Шилен
                107 Призрачный танцор
                108 Охотник за душами
                109 Страж теней
                110 Повелитель бури
                111 Призрачный мастер
                112 Жрец Шилен
                113 Титан
                114 Аватар
                115 Доминатор
                116 Глас судьбы
                117 Кладоискатель
                118 Мастер
                """.split("\n")) {
            final String s = row.trim();
            if (s.isEmpty()) {
                continue;
            }
            final int sp = s.indexOf(' ');
            NAMES.put(Integer.parseInt(s.substring(0, sp)), s.substring(sp + 1));
        }
    }

    private DefenseShop() {
    }

    static Offer offer(int itemId) {
        return BY_ID.get(itemId);
    }

    /** Gear, shots and scrolls above D are not sold. Potions stay: they are not a grade. */
    static boolean forSale(Offer o) {
        return o != null; // full GM shop of the run: every grade D..S, paid in run adena
    }

    static List<Offer> list(Kind kind, int grade, String group) {
        final List<Offer> out = new ArrayList<>();
        for (Offer o : ALL) {
            if (forSale(o) && (o.kind == kind) && (o.grade == grade) && ((group == null) || group.equals(o.group))) {
                out.add(o);
            }
        }
        return out;
    }

    static List<Offer> list(Kind kind) {
        final List<Offer> out = new ArrayList<>();
        for (Offer o : ALL) {
            if (forSale(o) && (o.kind == kind)) {
                out.add(o);
            }
        }
        return out;
    }

    static List<Offer> scrolls(boolean blessed) {
        final List<Offer> out = new ArrayList<>();
        for (Offer o : ALL) {
            if (forSale(o) && (o.kind == Kind.SCROLL) && (((o.flags & BLESSED) != 0) == blessed)) {
                out.add(o);
            }
        }
        return out;
    }

    /** Price of one piece, one pack of shots or potions, or one scroll. Unknown items cost nothing and are not sold. */
    static long price(int itemId, Prices prices) {
        final Offer o = BY_ID.get(itemId);
        if (!forSale(o) || (prices == null)) {
            return 0;
        }
        long base = switch (o.kind) {
            case ARMOR -> at(prices.armor, o.grade);
            case WEAPON -> at(prices.weapon, o.grade);
            case JEWEL -> at(prices.jewel, o.grade);
            case SHOT, ARROW -> at(prices.shot, o.grade);
            case POTION -> at(prices.potion, o.grade);
            case SCROLL -> at((o.flags & ARMOR_SCROLL) != 0 ? prices.scrollArmor : prices.scroll, o.grade);
        };
        if ((o.kind == Kind.SCROLL) && ((o.flags & BLESSED) != 0)) {
            base *= Math.max(1, prices.blessedMul);
        }
        return base;
    }

    /** How many items one click gives. Scrolls are sold by 1 or by 10. */
    static int[] counts(Offer o, int shotPack, int potionPack) {
        if (o == null) {
            return new int[0];
        }
        return switch (o.kind) {
            case SHOT, ARROW -> new int[] { Math.max(1, shotPack) };
            case POTION -> new int[] { Math.max(1, potionPack) };
            case SCROLL -> new int[] { 1, 10 };
            default -> new int[] { 1 };
        };
    }

    static boolean soulOrSpirit(Offer o) {
        return (o != null) && (o.kind == Kind.SHOT);
    }

    /** Classes this player may take right now: the next step of the same race, once the level allows it. */
    static List<Integer> offered(int classId, int level) {
        final List<Integer> out = new ArrayList<>();
        for (int[] e : EDGES) {
            if ((e[0] == classId) && (level >= e[2])) {
                out.add(e[1]);
            }
        }
        return out;
    }

    /** True when {@code classId} is an Interlude 3rd profession (88..118). */
    static boolean isThird(int classId) {
        return (classId >= 88) && (classId <= 118);
    }

    /**
     * Unique 3rd-class goal reachable from {@code classId}, or {@code classId} itself when already 3rd.
     * 0 when the line still branches (root / 1st with several 2nds) — caller should not treat it as taken.
     */
    static int thirdClassGoal(int classId) {
        if (isThird(classId)) {
            return classId;
        }
        final java.util.LinkedHashSet<Integer> thirds = new java.util.LinkedHashSet<>();
        collectThirds(classId, thirds);
        return thirds.size() == 1 ? thirds.iterator().next() : 0;
    }

    private static void collectThirds(int from, java.util.Set<Integer> out) {
        if (isThird(from)) {
            out.add(from);
            return;
        }
        boolean child = false;
        for (int[] e : EDGES) {
            if (e[0] == from) {
                child = true;
                collectThirds(e[1], out);
            }
        }
        if (!child && isThird(from)) {
            out.add(from);
        }
    }

    /**
     * The next class from {@code current} toward {@code goal}, once {@code level} allows that step. 0 when there is no step.
     */
    static int stepToward(int current, int goal, int level) {
        if ((current == goal) || (goal <= 0)) {
            return 0;
        }
        for (int child : offered(current, level)) {
            if ((child == goal) || reaches(child, goal)) {
                return child;
            }
        }
        return 0;
    }

    private static boolean reaches(int from, int goal) {
        if (from == goal) {
            return true;
        }
        for (int[] e : EDGES) {
            if ((e[0] == from) && reaches(e[1], goal)) {
                return true;
            }
        }
        return false;
    }

    static String className(int classId) {
        return NAMES.getOrDefault(classId, String.valueOf(classId));
    }

    /**
     * Potions of a defense run may be drunk by its participants. Elixirs never, outside the lobby.
     * Anything that is not a potion or an elixir is not this rule's business.
     */
    static boolean allowConsumable(boolean inLobby, boolean inRun, boolean potion, boolean elixir) {
        if (inLobby) {
            return true;
        }
        if (elixir) {
            return false;
        }
        if (potion) {
            return inRun;
        }
        return true;
    }

    static String gradeName(int grade) {
        return switch (grade) {
            case 0 -> "D";
            case 1 -> "C";
            case 2 -> "B";
            case 3 -> "A";
            case 4 -> "S";
            default -> "?";
        };
    }

    static int gradeOf(String token) {
        return switch (token == null ? "" : token) {
            case "D" -> 0;
            case "C" -> 1;
            case "B" -> 2;
            case "A" -> 3;
            case "S" -> 4;
            default -> -1;
        };
    }

    private static int at(int[] table, int index) {
        if ((table == null) || (index < 0) || (index >= table.length)) {
            return 0;
        }
        return Math.max(0, table[index]);
    }
}
