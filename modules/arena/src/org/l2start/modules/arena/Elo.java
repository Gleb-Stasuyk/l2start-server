package org.l2start.modules.arena;

import java.util.ArrayList;
import java.util.List;

/** Stage E5: pure rating rules (Elo, matchmaking window, anti-feed decision, title choice). Unit tested. */
final class Elo {
    private Elo() {
    }

    /** Expected score of A against B (0..1). */
    static double expected(double ra, double rb) {
        return 1.0 / (1.0 + Math.pow(10.0, (rb - ra) / 400.0));
    }

    /**
     * Rating change of A.
     * @param score 1 = A won, 0.5 = tie, 0 = A lost
     */
    static int delta(double ra, double rb, double score, int k) {
        return (int) Math.round(k * (score - expected(ra, rb)));
    }

    static double average(int[] ratings) {
        if (ratings.length == 0) {
            return 0;
        }
        long sum = 0;
        for (int r : ratings) {
            sum += r;
        }
        return (double) sum / ratings.length;
    }

    /**
     * Matchmaking window: base + step for every full stepSeconds waited; max = cap (0 = no cap, keeps growing). base &lt; 0 = ratings
     * ignored (plain FIFO).
     */
    static int window(long waitedMs, int base, int step, int stepSeconds, int max) {
        if (base < 0) {
            return Integer.MAX_VALUE;
        }
        final long steps = stepSeconds <= 0 ? 0 : Math.max(0, waitedMs) / (stepSeconds * 1000L);
        final long w = base + (steps * step);
        if ((max > 0) && (w > max)) {
            return max;
        }
        return (int) Math.min(Integer.MAX_VALUE, w);
    }

    /** Anti-feed settings (module config). Zero / false disables a check. */
    record FeedRules(boolean sameIp, boolean sameHwid, int pairPerDay, int minSeconds, int minDamage) {
    }

    /** One fighter's identity for anti-feed: account, IP, HWID (any may be null). */
    record Identity(String account, String ip, String hwid) {
    }

    /**
     * Why a finished match must not change ratings, or null when it is rated.
     * @param a identities of side A, b of side B
     * @param pairToday rated matches of these two sides (by accounts) today, before this one
     * @param damage damage dealt by side A and side B to opposing players
     */
    static String feedReason(FeedRules rules, List<Identity> a, List<Identity> b, int pairToday, long durationMs, double[] damage) {
        for (Identity x : a) {
            for (Identity y : b) {
                if (same(x.account(), y.account())) {
                    return "same account";
                }
                if (rules.sameIp() && same(x.ip(), y.ip())) {
                    return "same IP";
                }
                if (rules.sameHwid() && same(x.hwid(), y.hwid())) {
                    return "same HWID";
                }
            }
        }
        if ((rules.pairPerDay() > 0) && (pairToday >= rules.pairPerDay())) {
            return "same opponent " + pairToday + "x today";
        }
        if ((rules.minSeconds() > 0) && (durationMs < (rules.minSeconds() * 1000L))) {
            return "too short " + (durationMs / 1000) + "s";
        }
        if ((rules.minDamage() > 0) && ((damage[0] < rules.minDamage()) || (damage[1] < rules.minDamage()))) {
            return "no damage " + (long) damage[0] + "/" + (long) damage[1];
        }
        return null;
    }

    private static boolean same(String x, String y) {
        return (x != null) && !x.isBlank() && x.equalsIgnoreCase(y);
    }

    /** Order-independent key of two sides by accounts (for the same-opponent-per-day count). */
    static String pairKey(List<Identity> a, List<Identity> b) {
        final String x = side(a);
        final String y = side(b);
        return x.compareTo(y) <= 0 ? x + "|" + y : y + "|" + x;
    }

    private static String side(List<Identity> s) {
        final List<String> acc = new ArrayList<>();
        for (Identity i : s) {
            acc.add(i.account() == null ? "?" : i.account().toLowerCase());
        }
        acc.sort(null);
        return String.join(",", acc);
    }

    /** A title tier: from this rating on. */
    record Tier(int rating, String title) {
    }

    /** Parses "1600:Gladiator;1400:Duelist" (highest first after sorting); bad parts are skipped. */
    static List<Tier> tiers(String spec) {
        final List<Tier> list = new ArrayList<>();
        if (spec == null) {
            return list;
        }
        for (String part : spec.split(";")) {
            final int c = part.indexOf(':');
            if (c <= 0) {
                continue;
            }
            try {
                final String t = part.substring(c + 1).trim();
                if (!t.isEmpty()) {
                    list.add(new Tier(Integer.parseInt(part.substring(0, c).trim()), t.length() > 16 ? t.substring(0, 16) : t));
                }
            } catch (NumberFormatException e) {
                // skipped
            }
        }
        list.sort((x, y) -> Integer.compare(y.rating(), x.rating()));
        return list;
    }

    /**
     * Arena title for a player: top-1 1x1 title, else top-1 party title, else the highest tier reached by the 1x1 rating (only with
     * enough games). Empty string = no arena title.
     */
    static String title(boolean top1x1, boolean topParty, int rating1x1, int games1x1, int minGames, String top1x1Title, String topPartyTitle, List<Tier> tiers) {
        if (top1x1 && (top1x1Title != null) && !top1x1Title.isBlank()) {
            return top1x1Title;
        }
        if (topParty && (topPartyTitle != null) && !topPartyTitle.isBlank()) {
            return topPartyTitle;
        }
        if (games1x1 >= minGames) {
            for (Tier t : tiers) {
                if (rating1x1 >= t.rating()) {
                    return t.title();
                }
            }
        }
        return "";
    }
}
