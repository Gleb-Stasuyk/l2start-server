package org.l2start.modules.arena;

import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.network.GameClient;
import org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage;
import org.l2jmobius.gameserver.entity.World;
import org.l2start.platform.api.ModuleContext;

/**
 * Stage E5: Elo ratings (1x1 and party, per player), anti-feed, arena titles, .rating page. Ratings of online players are cached;
 * the tables mod_arena_player (rating_1x1, rating_party, games_*, arena_title) and mod_arena_match (one row per finished match)
 * are written asynchronously, so the site (E7) can read them.
 */
final class ArenaRating {
    /** Cached rating record of a player. */
    static final class Rec {
        volatile int r1;
        volatile int rp;
        volatile int g1;
        volatile int gp;
        volatile String title = "";

        Rec(int start) {
            r1 = start;
            rp = start;
        }
    }

    /** One line of a top list. */
    record Top(int charId, String name, int rating, int games) {
    }

    private final ModuleContext ctx;
    private final Map<Integer, Rec> recs = new ConcurrentHashMap<>();
    private final Map<String, Integer> pairsToday = new ConcurrentHashMap<>();
    private volatile LocalDate day = LocalDate.now();
    private volatile List<Top> top1x1 = List.of();
    private volatile List<Top> topParty = List.of();

    ArenaRating(ModuleContext ctx) {
        this.ctx = ctx;
    }

    private int start() {
        return ctx.config().getInt("RatingStart");
    }

    Rec rec(int charId) {
        return recs.computeIfAbsent(charId, id -> new Rec(start()));
    }

    int rating(int charId, boolean party) {
        final Rec r = rec(charId);
        return party ? r.rp : r.r1;
    }

    /** Party rating of a team: average of the members' party ratings. */
    int teamRating(List<Integer> ids) {
        final int[] r = new int[ids.size()];
        for (int i = 0; i < r.length; i++) {
            r[i] = rating(ids.get(i), true);
        }
        return (int) Math.round(Elo.average(r));
    }

    /** Allowed rating difference for an entry that joined at {@code joinedAt}. */
    int window(long joinedAt, long now) {
        return Elo.window(joinedAt < 0 ? 0 : now - joinedAt, ctx.config().getInt("MatchWindow"), ctx.config().getInt("MatchWindowStep"), ctx.config().getInt("MatchWindowStepSeconds"), ctx.config().getInt("MatchWindowMax"));
    }

    static Elo.Identity identity(Player p) {
        final GameClient c = p.getClient();
        String ip = null;
        String hwid = null;
        if (c != null) {
            ip = c.getIp();
            if (c.getHardwareInfo() != null) {
                hwid = c.getHardwareInfo().getMacAddress();
            }
        }
        return new Elo.Identity(p.getAccountName(), ip, hwid);
    }

    // ---------- load / titles ----------

    /** On login: load the record (async), then apply the arena title. */
    void load(Player p) {
        final int charId = p.getObjectId();
        ctx.scheduler().schedule("rating-load", Duration.ZERO, () -> {
            try {
                ctx.db().queryOne("SELECT rating_1x1, rating_party, games_1x1, games_party, arena_title FROM " + ctx.db().table("player") + " WHERE char_id = ?", rs -> {
                    final Rec r = rec(charId);
                    r.r1 = rs.getInt(1);
                    r.rp = rs.getInt(2);
                    r.g1 = rs.getInt(3);
                    r.gp = rs.getInt(4);
                    r.title = rs.getString(5) == null ? "" : rs.getString(5);
                    return r;
                }, charId);
            } catch (Exception e) {
                ctx.log().warn("rating load failed: " + e.getMessage());
            }
            final Player online = World.getPlayer(charId);
            if (online != null) {
                applyTitle(online);
            }
        });
    }

    void forget(int charId) {
        recs.remove(charId);
    }

    /** Reads both top-10 lists from the table, then refreshes titles of online players. */
    void refreshTop() {
        try {
            final int minGames = ctx.config().getInt("RatingTopMinGames");
            final String t = ctx.db().table("player");
            top1x1 = List.copyOf(ctx.db().query("SELECT char_id, char_name, rating_1x1, games_1x1 FROM " + t + " WHERE games_1x1 >= ? ORDER BY rating_1x1 DESC, games_1x1 DESC LIMIT 10", rs -> new Top(rs.getInt(1), rs.getString(2), rs.getInt(3), rs.getInt(4)), minGames));
            topParty = List.copyOf(ctx.db().query("SELECT char_id, char_name, rating_party, games_party FROM " + t + " WHERE games_party >= ? ORDER BY rating_party DESC, games_party DESC LIMIT 10", rs -> new Top(rs.getInt(1), rs.getString(2), rs.getInt(3), rs.getInt(4)), minGames));
        } catch (Exception e) {
            ctx.log().warn("rating top failed: " + e.getMessage());
            return;
        }
        for (Integer id : new ArrayList<>(recs.keySet())) {
            final Player p = World.getPlayer(id);
            if (p != null) {
                applyTitle(p);
            }
        }
    }

    private static boolean first(List<Top> top, int charId) {
        return !top.isEmpty() && (top.get(0).charId() == charId);
    }

    /** Sets the arena title; a title the player set himself (not given by the arena) is never overwritten. */
    void applyTitle(Player p) {
        if (!ctx.config().getBoolean("Titles")) {
            return;
        }
        final Rec r = rec(p.getObjectId());
        final String want = Elo.title(first(top1x1, p.getObjectId()), first(topParty, p.getObjectId()), r.r1, r.g1, ctx.config().getInt("RatingTopMinGames"), ctx.config().getString("TitleTop1x1"), ctx.config().getString("TitleTopParty"), Elo.tiers(ctx.config().getString("TitleTiers")));
        final String current = p.getTitle() == null ? "" : p.getTitle();
        if (want.equals(r.title) && current.equals(want)) {
            return;
        }
        if (!current.isEmpty() && !current.equals(r.title)) {
            return; // own title
        }
        p.setTitle(want);
        p.broadcastTitleInfo();
        final String old = r.title;
        r.title = want;
        ctx.log().info("title: " + p.getName() + " '" + old + "' -> '" + want + "'");
        final int charId = p.getObjectId();
        ctx.scheduler().schedule("rating-title", Duration.ZERO, () -> {
            try {
                ctx.db().update("UPDATE " + ctx.db().table("player") + " SET arena_title = ? WHERE char_id = ?", want, charId);
            } catch (Exception e) {
                ctx.log().warn("title not stored: " + e.getMessage());
            }
        });
    }

    // ---------- match result ----------

    /**
     * Applies Elo to both sides (team average for party), unless anti-feed says the match is unrated; logs and stores everything.
     * @param winner 0, 1 or MatchScore.TIE
     */
    synchronized void onMatchEnd(boolean bot, boolean party, int[][] ids, String[] labels, List<List<Elo.Identity>> ident, int winner, int winsA, int winsB, boolean forfeit, long durationMs, double[] damage) {
        final LocalDate today = LocalDate.now();
        if (!today.equals(day)) {
            day = today;
            pairsToday.clear();
        }
        final String key = (party ? "P:" : "S:") + Elo.pairKey(ident.get(0), ident.get(1));
        final int pairCount = pairsToday.getOrDefault(key, 0);
        final Elo.FeedRules rules = new Elo.FeedRules(ctx.config().getBoolean("AntiFeedSameIp"), ctx.config().getBoolean("AntiFeedSameHwid"), ctx.config().getInt("AntiFeedPairPerDay"), ctx.config().getInt("AntiFeedMinSeconds"), ctx.config().getInt("AntiFeedMinDamage"));
        // E6: a match against bots is never rated; the bot side never gets ratings, games, titles or a place in the top
        final String reason = bot ? "bot" : Elo.feedReason(rules, ident.get(0), ident.get(1), pairCount, durationMs, damage);
        final double[] avg = new double[2];
        for (int s = 0; s < 2; s++) {
            final int[] r = new int[ids[s].length];
            for (int i = 0; i < r.length; i++) {
                r[i] = bot ? 0 : rating(ids[s][i], party); // bots may be on both sides (allies)
            }
            avg[s] = Elo.average(r);
        }
        final double scoreA = winner == MatchScore.TIE ? 0.5 : (winner == 0 ? 1.0 : 0.0);
        final int k = ctx.config().getInt("RatingK");
        final int[] delta = new int[2];
        if (reason == null) {
            delta[0] = Elo.delta(avg[0], avg[1], scoreA, k);
            delta[1] = Elo.delta(avg[1], avg[0], 1.0 - scoreA, k);
            pairsToday.merge(key, 1, Integer::sum);
        }
        final String kind = party ? "party" : "1x1";
        if (reason == null) {
            ctx.log().info("rating " + kind + ": " + labels[0] + " " + Math.round(avg[0]) + (delta[0] >= 0 ? "+" : "") + delta[0] + ", " + labels[1] + " " + Math.round(avg[1]) + (delta[1] >= 0 ? "+" : "") + delta[1]);
        } else {
            ctx.log().info("anti-feed " + kind + ": " + labels[0] + " vs " + labels[1] + " not rated (" + reason + ")");
            ctx.metrics().counter("antiFeed").inc();
        }
        final int[][] after = new int[2][];
        for (int s = 0; s < 2; s++) {
            after[s] = new int[ids[s].length];
            for (int i = 0; i < ids[s].length; i++) {
                if (bot) {
                    continue; // no rating, no games
                }
                final Rec r = rec(ids[s][i]);
                if (party) {
                    r.rp = Math.max(0, r.rp + delta[s]);
                    r.gp++;
                    after[s][i] = r.rp;
                } else {
                    r.r1 = Math.max(0, r.r1 + delta[s]);
                    r.g1++;
                    after[s][i] = r.r1;
                }
            }
        }
        final String pt = ctx.db().table("player");
        final String mt = ctx.db().table("match");
        final long now = System.currentTimeMillis();
        ctx.scheduler().schedule("rating-store", Duration.ZERO, () -> {
            final String col = party ? "party" : "1x1";
            for (int s = 0; s < (bot ? 0 : 2); s++) {
                for (int i = 0; i < ids[s].length; i++) {
                    try {
                        ctx.db().update("UPDATE " + pt + " SET rating_" + col + " = ?, games_" + col + " = games_" + col + " + 1 WHERE char_id = ?", after[s][i], ids[s][i]);
                    } catch (Exception e) {
                        ctx.log().warn("rating not stored: " + e.getMessage());
                    }
                }
            }
            try {
                ctx.db().update("INSERT INTO " + mt + " (mode, finished_at, duration_ms, team_a, team_b, wins_a, wins_b, winner, forfeit, rated, reason, rating_a, rating_b, delta_a, delta_b, bot) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)",
                    kind, now, durationMs, csv(ids[0]), csv(ids[1]), winsA, winsB, winner == MatchScore.TIE ? -1 : winner, forfeit ? 1 : 0, reason == null ? 1 : 0, reason, (int) Math.round(avg[0]), (int) Math.round(avg[1]), delta[0], delta[1], bot ? 1 : 0);
            } catch (Exception e) {
                ctx.log().warn("match row not stored: " + e.getMessage());
            }
            refreshTop();
        });
    }

    private static String csv(int[] ids) {
        final StringBuilder sb = new StringBuilder();
        for (int id : ids) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(id);
        }
        return sb.toString();
    }

    // ---------- .rating page ----------

    void show(Player p, int npcObjectId) {
        final Rec r = rec(p.getObjectId());
        final StringBuilder sb = new StringBuilder("<html><title>").append(ctx.i18n().get(p, "arena.rating.title")).append("</title><body>");
        sb.append("<center><font color=\"LEVEL\">").append(p.getName()).append("</font></center><br>");
        sb.append("<table width=270><tr><td width=135>1x1</td><td width=135>").append(ctx.i18n().get(p, "arena.rating.party")).append("</td></tr>");
        sb.append("<tr><td><font color=\"00FF00\">").append(r.r1).append("</font> (").append(r.g1).append(")</td><td><font color=\"00FF00\">").append(r.rp).append("</font> (").append(r.gp).append(")</td></tr></table><br>");
        top(sb, p, "1x1", top1x1);
        top(sb, p, ctx.i18n().get(p, "arena.rating.party"), topParty);
        sb.append("<font color=\"808080\">").append(ctx.i18n().get(p, "arena.rating.note", ctx.config().getInt("RatingTopMinGames"))).append("</font>");
        sb.append("</body></html>");
        final NpcHtmlMessage msg = new NpcHtmlMessage(npcObjectId);
        msg.setHtml(sb.toString());
        p.sendPacket(msg);
    }

    private void top(StringBuilder sb, Player p, String head, List<Top> list) {
        sb.append("<font color=\"LEVEL\">").append(ctx.i18n().get(p, "arena.rating.top", head)).append("</font><br1>");
        sb.append("<table width=270>");
        if (list.isEmpty()) {
            sb.append("<tr><td><font color=\"808080\">").append(ctx.i18n().get(p, "arena.rating.empty")).append("</font></td></tr>");
        }
        int n = 1;
        for (Top t : list) {
            final String color = t.charId() == p.getObjectId() ? "00FF00" : "FFFFFF";
            sb.append("<tr><td width=25>").append(n++).append(".</td><td width=165><font color=\"").append(color).append("\">").append(t.name()).append("</font></td><td width=80>").append(t.rating()).append(" (").append(t.games()).append(")</td></tr>");
        }
        sb.append("</table><br>");
    }
}
