package org.l2start.modules.arena;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

import org.l2jmobius.gameserver.entity.World;
import org.l2jmobius.gameserver.entity.WorldObject;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.Summon;
import org.l2jmobius.gameserver.entity.groups.Party;
import org.l2jmobius.gameserver.entity.instancezone.Instance;
import org.l2jmobius.gameserver.entity.zone.ZoneType;
import org.l2jmobius.gameserver.managers.InstanceManager;
import org.l2jmobius.gameserver.managers.ZoneManager;
import org.l2jmobius.gameserver.network.SystemMessageId;
import org.l2jmobius.gameserver.network.serverpackets.ExShowScreenMessage;
import org.l2jmobius.gameserver.network.serverpackets.SkillCoolTime;
import org.l2jmobius.gameserver.network.serverpackets.SystemMessage;
import org.l2start.platform.api.ModuleContext;

/**
 * Stages E3/E4: 1x1 and party matches on one engine. A match has two teams (1 player each in 1x1, N vs N in party mode, a separate
 * queue per party size N = PartyMinSize..PartyMaxSize). Summons follow BlockSummons1x1 / BlockSummonsParty (default: allowed);
 * they never keep a team alive, are dismissed before each round and on the way back to the lobby.
 * Every match runs in its own dynamic copy of the Coliseum instance (template 3049): several matches at once, players see
 * only their match. One 1-second tick drives all matches. A member who disconnects, teleports or leaves the zone is out
 * (counts as dead); the team forfeits only when all its members are out.
 */
final class ArenaMatches {
    enum Phase {
        FOUND,
        COUNTDOWN,
        FIGHT,
        BETWEEN,
        END
    }

    enum Mode {
        SOLO,
        PARTY
    }

    final class Match {
        final Mode mode;
        final int[][] ids;
        final boolean[][] out;
        final String[] names;
        final MatchScore score;
        int instanceId;
        /** Where the match is fought. */
        ArenaMaps.ArenaMap map;
        volatile Phase phase = Phase.FOUND;
        long phaseEnds;
        int lastAnnounced = -1;
        /** E5: when the fight part starts (after the "found" pause), damage dealt by each side to opposing players, identities. */
        final long fightFrom;
        final double[] damage = new double[2];
        final List<List<Elo.Identity>> ident;
        /** E6: a match against bots (never rated); bot object ids; when the current round's fight began; hesitation per bot. */
        boolean bot;
        final Set<Integer> bots = ConcurrentHashMap.newKeySet();
        long roundStart;
        final Map<Integer, Long> hesitate = new ConcurrentHashMap<>();

        Match(Mode mode, List<Player> a, List<Player> b, int bestOf, long now, int foundSeconds) {
            this.mode = mode;
            ids = new int[][] { a.stream().mapToInt(Player::getObjectId).toArray(), b.stream().mapToInt(Player::getObjectId).toArray() };
            out = new boolean[][] { new boolean[ids[0].length], new boolean[ids[1].length] };
            names = new String[] { a.get(0).getName(), b.get(0).getName() };
            score = new MatchScore(bestOf);
            phaseEnds = now + (foundSeconds * 1000L);
            fightFrom = phaseEnds;
            ident = List.of(a.stream().map(ArenaRating::identity).toList(), b.stream().map(ArenaRating::identity).toList());
        }

        int side(int objectId) {
            for (int s = 0; s < 2; s++) {
                for (int id : ids[s]) {
                    if (id == objectId) {
                        return s;
                    }
                }
            }
            return -1;
        }

        /** Members of a side still in the match (not out); null entries are skipped by callers. */
        List<Player> active(int side) {
            final List<Player> list = new ArrayList<>();
            for (int i = 0; i < ids[side].length; i++) {
                if (!out[side][i]) {
                    final Player p = World.getPlayer(ids[side][i]);
                    if (p != null) {
                        list.add(p);
                    }
                }
            }
            return list;
        }

        List<Player> all() {
            final List<Player> list = new ArrayList<>(active(0));
            list.addAll(active(1));
            return list;
        }

        String label(int side) {
            return mode == Mode.PARTY ? names[side] + " (" + ids[side].length + ")" : names[side];
        }
    }

    /** Snapshot of a queued party: leader, exact member set, match size (larger than the members = bot allies fill the rest). */
    private record QueuedParty(int leader, Set<Integer> members, int size) {
        boolean allies() {
            return size > members.size();
        }
    }

    final MatchQueue queue = new MatchQueue();
    /** E5 ratings (set by the module right after construction). */
    ArenaRating rating;
    /** E6 bot opponents; null when bots-core is off. */
    volatile BotSupply bots;
    /** E6: queue entries (player or party leader ids) whose bot opponents are being logged in. */
    private final Set<Integer> botFilling = ConcurrentHashMap.newKeySet();
    private final java.util.Random rnd = new java.util.Random();
    /** One FIFO per party size: a party of N meets only a party of N. */
    private final Map<Integer, MatchQueue> partyQueues = new ConcurrentHashMap<>();
    private final Map<Integer, QueuedParty> queuedParties = new ConcurrentHashMap<>();
    private final Map<Integer, Match> byPlayer = new ConcurrentHashMap<>();
    private final List<Match> matches = new CopyOnWriteArrayList<>();
    private final ModuleContext ctx;
    private final ArenaLoadout loadout;
    private final ArenaModule module;
    private volatile ZoneType zone;
    /** Arena maps (data/maps.xml + the Coliseum from StartA/StartB/MatchZone) and the last map of each team leader. */
    private volatile ArenaMaps maps;
    private final Map<Integer, String> lastMap = new ConcurrentHashMap<>();

    ArenaMatches(ModuleContext ctx, ArenaLoadout loadout, ArenaModule module) {
        this.ctx = ctx;
        this.loadout = loadout;
        this.module = module;
    }

    void resolveZone() {
        final String name = ctx.config().getString("MatchZone");
        zone = ZoneManager.getInstance().getZoneByName(name);
        if (zone == null) {
            ctx.log().warn("match zone " + name + " not found: arena matches are off");
        }
        loadMaps();
    }

    void loadMaps() {
        final ArenaRules.Point a = ArenaRules.parsePoint(ctx.config().getString("StartA"));
        final ArenaRules.Point b = ArenaRules.parsePoint(ctx.config().getString("StartB"));
        ArenaMaps loaded;
        try {
            loaded = ArenaMaps.load(ctx.resources().path("data/maps.xml"), a, b);
        } catch (Exception e) {
            ctx.log().warn("data/maps.xml: " + e.getMessage() + "; only the Coliseum is used");
            loaded = new ArenaMaps(Map.of(ArenaMaps.COLISEUM, new ArenaMaps.ArenaMap(ArenaMaps.COLISEUM, a, b, 148047, 150956, 46276, 47053, -3587, -3387, 80, true)));
        }
        for (String id : loaded.ids()) {
            for (String bad : ArenaMaps.check(loaded.get(id))) {
                ctx.log().warn("map " + bad);
            }
        }
        maps = loaded;
        final List<String> unknown = new ArrayList<>();
        final List<String> party = loaded.pool(ctx.config().getList("PartyMaps"), unknown);
        final List<String> solo = loaded.pool(ctx.config().getList("OneVsOneMaps"), unknown);
        if (!unknown.isEmpty()) {
            ctx.log().warn("unknown arena maps in PartyMaps/OneVsOneMaps (ignored): " + unknown);
        }
        ctx.log().info("arena maps: " + loaded.ids() + "; party pool " + party + ", 1x1 pool " + (solo.isEmpty() ? List.of(ArenaMaps.COLISEUM) : solo));
    }

    /** A known map id (lower case) or null. */
    String mapId(String text) {
        final ArenaMaps all = maps;
        final ArenaMaps.ArenaMap m = all == null ? null : all.get(text);
        return m == null ? null : m.id();
    }

    Set<String> mapIds() {
        final ArenaMaps all = maps;
        return all == null ? Set.of() : all.ids();
    }

    private ArenaMaps.ArenaMap chooseMap(Mode mode, List<Player> a, List<Player> b, String forced) {
        final ArenaMaps all = maps;
        if (all == null) {
            loadMaps();
            return chooseMap(mode, a, b, forced);
        }
        String id = forced == null ? null : mapId(forced);
        if (id == null) {
            final List<String> pool = all.pool(ctx.config().getList(mode == Mode.PARTY ? "PartyMaps" : "OneVsOneMaps"), null);
            final Set<String> avoid = new HashSet<>();
            if (ctx.config().getBoolean("MapNoRepeat")) {
                for (List<Player> team : List.of(a, b)) {
                    final String last = team.isEmpty() ? null : lastMap.get(team.get(0).getObjectId());
                    if (last != null) {
                        avoid.add(last);
                    }
                }
            }
            id = ArenaMaps.pick(pool, avoid, rnd);
        }
        for (List<Player> team : List.of(a, b)) {
            if (!team.isEmpty()) {
                lastMap.put(team.get(0).getObjectId(), id);
            }
        }
        final ArenaMaps.ArenaMap m = all.get(id);
        return m == null ? all.get(ArenaMaps.COLISEUM) : m;
    }

    /** The map with the Coliseum starts re-read (StartA/StartB are reloadable). */
    private ArenaMaps.ArenaMap live(ArenaMaps.ArenaMap m) {
        if (!m.zoneBounds()) {
            return m;
        }
        return new ArenaMaps.ArenaMap(m.id(), ArenaRules.parsePoint(ctx.config().getString("StartA")), ArenaRules.parsePoint(ctx.config().getString("StartB")), m.xMin(), m.xMax(), m.yMin(), m.yMax(), m.zMin(), m.zMax(), m.spacing(), true);
    }

    boolean inMatch(Player p) {
        return byPlayer.containsKey(p.getObjectId());
    }

    /** Participant who must not act: countdown, between rounds, match end. */
    boolean held(Player p) {
        final Match m = byPlayer.get(p.getObjectId());
        return (m != null) && ((m.phase == Phase.COUNTDOWN) || (m.phase == Phase.BETWEEN) || (m.phase == Phase.END));
    }

    /** Whether the player may have a summon now: in a match per mode (BlockSummons1x1 / BlockSummonsParty), elsewhere yes (lobby). */
    boolean summonsAllowed(Player p) {
        final Match m = byPlayer.get(p.getObjectId());
        if (m == null) {
            return true;
        }
        return !ctx.config().getBoolean(m.mode == Mode.PARTY ? "BlockSummonsParty" : "BlockSummons1x1");
    }

    /**
     * Friendly damage in a match (hook P14-DAMAGE-BLOCK): attacker and target (players or their summons) belong to the same team,
     * including a summon hitting its own owner.
     */
    boolean friendly(org.l2jmobius.gameserver.entity.actor.Creature attacker, org.l2jmobius.gameserver.entity.actor.Creature target) {
        if ((attacker == null) || (target == null) || (attacker == target)) {
            return false;
        }
        final Player a = attacker.asPlayer();
        final Player t = target.asPlayer();
        if ((a == null) || (t == null)) {
            return false;
        }
        final Match m = byPlayer.get(a.getObjectId());
        if ((m == null) || (byPlayer.get(t.getObjectId()) != m)) {
            return false;
        }
        return m.side(a.getObjectId()) == m.side(t.getObjectId());
    }

    /** True when {@code target} (player or summon) is on the attacker's team in the same match: no friendly fire. */
    boolean teammate(Player attacker, WorldObject target) {
        if ((attacker == null) || (target == null)) {
            return false;
        }
        Player other = null;
        if (target.isPlayer()) {
            other = target.asPlayer();
        } else if (target instanceof Summon s) {
            other = s.getOwner();
        }
        if ((other == null) || (other == attacker)) {
            return false;
        }
        final Match m = byPlayer.get(attacker.getObjectId());
        return (m != null) && (byPlayer.get(other.getObjectId()) == m) && (m.side(attacker.getObjectId()) == m.side(other.getObjectId()));
    }

    // ---------- queues ----------

    /** Missions (waves run, FFA queue or game) of a player: the modes exclude each other. */
    volatile java.util.function.Predicate<Player> otherMode = p -> false;

    boolean ready(Player p) {
        return readyBase(p) && !otherMode.test(p);
    }

    /** Ready to fight: online, alive, in the lobby, 3rd profession, arena weapon, not in a 1x1/party match. */
    boolean readyBase(Player p) {
        return (p != null) && p.isOnline() && !p.isDead() && ArenaLoadout.inLobby(p) && ArenaLoadout.thirdClass(p) && hasArenaWeapon(p) && !inMatch(p);
    }

    /** A map by id for the missions (unknown or empty = the Coliseum), with the Coliseum starts re-read. */
    ArenaMaps.ArenaMap mapFor(String id) {
        ArenaMaps all = maps;
        if (all == null) {
            loadMaps();
            all = maps;
        }
        ArenaMaps.ArenaMap m = all.get(id);
        if (m == null) {
            if ((id != null) && !id.isBlank()) {
                ctx.log().warn("unknown arena map '" + id + "', using the Coliseum");
            }
            m = all.get(ArenaMaps.COLISEUM);
        }
        return live(m);
    }

    static boolean hasArenaWeapon(Player p) {
        return (p.getActiveWeaponInstance() != null) && (p.getActiveWeaponInstance().getTemplate().isWeapon());
    }

    int teamSize(Player p) {
        return teamOf(p).size();
    }

    boolean queuedAnywhere(Player p) {
        if (queue.contains(p.getObjectId())) {
            return true;
        }
        for (QueuedParty q : queuedParties.values()) {
            if (q.members().contains(p.getObjectId())) {
                return true;
            }
        }
        return false;
    }

    void join(Player p) {
        if (inMatch(p) || queuedAnywhere(p)) {
            p.sendMessage(ctx.i18n().get(p, "arena.queue.already"));
            return;
        }
        if (otherMode.test(p)) {
            p.sendMessage(ctx.i18n().get(p, "arena.mode.busy"));
            return;
        }
        if (zone == null) {
            p.sendMessage(ctx.i18n().get(p, "arena.queue.off"));
            return;
        }
        if (!ready(p)) {
            p.sendMessage(ctx.i18n().get(p, "arena.queue.notReady"));
            return;
        }
        queue.join(p.getObjectId());
        p.sendMessage(ctx.i18n().get(p, "arena.queue.joined", queue.size()));
    }

    /** E5: party rating of a queued party = average party rating of its members. */
    private int partyRating(int leaderId) {
        final QueuedParty q = queuedParties.get(leaderId);
        return q == null ? rating.rating(leaderId, true) : rating.teamRating(new ArrayList<>(q.members()));
    }

    /** E5 anti-feed: damage dealt to an opposing player during a round (summon damage counts for its owner). */
    void onDamage(Player target, org.l2jmobius.gameserver.entity.actor.Creature attacker, double amount) {
        if ((attacker == null) || (amount <= 0)) {
            return;
        }
        final Player a = attacker.asPlayer();
        if (a == null) {
            return;
        }
        final Match m = byPlayer.get(target.getObjectId());
        if ((m == null) || (m.phase != Phase.FIGHT) || (byPlayer.get(a.getObjectId()) != m)) {
            return;
        }
        final int side = m.side(a.getObjectId());
        if ((side >= 0) && (side != m.side(target.getObjectId()))) {
            synchronized (m.damage) {
                m.damage[side] += amount;
            }
        }
    }

    /** Party size allowed in party mode: PartyMinSize..PartyMaxSize, and 1 only with PartySoloTest. */
    static boolean sizeAllowed(int size, int min, int max, boolean soloTest) {
        return ((size >= min) && (size <= max)) || ((size == 1) && soloTest);
    }

    private boolean sizeAllowed(int size) {
        return sizeAllowed(size, ctx.config().getInt("PartyMinSize"), ctx.config().getInt("PartyMaxSize"), ctx.config().getBoolean("PartySoloTest"));
    }

    private MatchQueue partyQueue(int size) {
        return partyQueues.computeIfAbsent(size, k -> new MatchQueue());
    }

    private int partiesWaiting() {
        int n = 0;
        for (MatchQueue q : partyQueues.values()) {
            n += q.size();
        }
        return n;
    }

    /** Current members of the player's team for party mode: the party, or the lone player (PartySoloTest). */
    private static List<Player> teamOf(Player p) {
        final Party party = p.getParty();
        return party == null ? List.of(p) : new ArrayList<>(party.getMembers());
    }

    void joinParty(Player p) {
        final Party party = p.getParty();
        if (zone == null) {
            p.sendMessage(ctx.i18n().get(p, "arena.queue.off"));
            return;
        }
        if ((party != null) && !party.isLeader(p)) {
            p.sendMessage(ctx.i18n().get(p, "arena.party.notLeader"));
            return;
        }
        final List<Player> team = teamOf(p);
        final int size = team.size();
        if (!sizeAllowed(size)) {
            p.sendMessage(ctx.i18n().get(p, "arena.party.size", ctx.config().getInt("PartyMinSize"), ctx.config().getInt("PartyMaxSize")));
            return;
        }
        for (Player m : team) {
            if (inMatch(m) || queuedAnywhere(m) || otherMode.test(m)) {
                p.sendMessage(ctx.i18n().get(p, "arena.party.busy", m.getName()));
                return;
            }
            if (!ready(m)) {
                p.sendMessage(ctx.i18n().get(p, "arena.party.notReady", m.getName()));
                return;
            }
        }
        final Set<Integer> ids = ConcurrentHashMap.newKeySet();
        team.forEach(m -> ids.add(m.getObjectId()));
        queuedParties.put(p.getObjectId(), new QueuedParty(p.getObjectId(), ids, size));
        partyQueue(size).join(p.getObjectId());
        for (Player m : team) {
            m.sendMessage(ctx.i18n().get(m, "arena.party.joined", size, partyQueue(size).size()));
        }
    }

    /** A team of {@code members} players may take a match of {@code size} with bot allies (1 <= members < size, size allowed). */
    static boolean alliesAllowed(int members, int size, int min, int max) {
        return (members >= 1) && (members < size) && (size >= Math.max(2, min)) && (size <= max);
    }

    private boolean alliesAllowed(int members, int size) {
        return alliesAllowed(members, size, ctx.config().getInt("PartyMinSize"), ctx.config().getInt("PartyMaxSize"));
    }

    private boolean botsOn() {
        return (bots != null) && ctx.config().getBoolean("BotsEnabled");
    }

    /**
     * Party match of {@code size} with bot allies: a lone player or an incomplete party queues for size N, bots fill his team up
     * to N. The enemy is a party of N from the same queue, else bots after BotFillSeconds; {@code now} = bots at once. A full
     * team goes to the normal party queue (or a bot match with {@code now}). Never rated.
     */
    void joinAllies(Player p, int size, boolean now) {
        final Party party = p.getParty();
        if (zone == null) {
            p.sendMessage(ctx.i18n().get(p, "arena.queue.off"));
            return;
        }
        if ((party != null) && !party.isLeader(p)) {
            p.sendMessage(ctx.i18n().get(p, "arena.party.notLeader"));
            return;
        }
        final List<Player> team = teamOf(p);
        final int min = Math.max(2, ctx.config().getInt("PartyMinSize"));
        final int max = ctx.config().getInt("PartyMaxSize");
        if ((size < min) || (size > max) || (team.size() > size)) {
            p.sendMessage(ctx.i18n().get(p, "arena.allies.size", min, max, team.size()));
            return;
        }
        if (team.size() == size) {
            if (now) {
                if (!ready(p)) {
                    p.sendMessage(ctx.i18n().get(p, "arena.party.notReady", p.getName()));
                    return;
                }
                final String why = startBotMatch(p, true, "button");
                if (why != null) {
                    p.sendMessage(ctx.i18n().get(p, "arena.allies.off"));
                    ctx.log().info("bot match for " + p.getName() + " not started: " + why);
                }
            } else {
                joinParty(p);
            }
            return;
        }
        if (!botsOn()) {
            p.sendMessage(ctx.i18n().get(p, "arena.allies.off"));
            return;
        }
        for (Player m : team) {
            if (inMatch(m) || queuedAnywhere(m) || otherMode.test(m)) {
                p.sendMessage(ctx.i18n().get(p, "arena.party.busy", m.getName()));
                return;
            }
            if (!ready(m)) {
                p.sendMessage(ctx.i18n().get(p, "arena.party.notReady", m.getName()));
                return;
            }
        }
        if (now) {
            final String why = startFilled(p, null, size, "button", null);
            if (why != null) {
                p.sendMessage(ctx.i18n().get(p, "arena.allies.off"));
                ctx.log().info("ally match for " + p.getName() + " not started: " + why);
            } else {
                for (Player m : team) {
                    m.sendMessage(ctx.i18n().get(m, "arena.allies.coming", size - team.size()));
                }
            }
            return;
        }
        final Set<Integer> ids = ConcurrentHashMap.newKeySet();
        team.forEach(m -> ids.add(m.getObjectId()));
        queuedParties.put(p.getObjectId(), new QueuedParty(p.getObjectId(), ids, size));
        partyQueue(size).join(p.getObjectId());
        ctx.log().info("ally queue: " + p.getName() + " (" + team.size() + " players + " + (size - team.size()) + " bot allies) for " + size + "x" + size);
        for (Player m : team) {
            m.sendMessage(ctx.i18n().get(m, "arena.allies.joined", size, size - team.size(), ctx.config().getInt("BotFillSeconds")));
        }
    }

    /** The queued party is unchanged (same leader, same members, all ready) and still of the configured size. */
    private boolean partyValid(int leaderId) {
        final QueuedParty q = queuedParties.get(leaderId);
        final Player leader = World.getPlayer(leaderId);
        if ((q == null) || (leader == null) || !leader.isOnline()) {
            return false;
        }
        final Party party = leader.getParty();
        if ((party != null) && !party.isLeader(leader)) {
            return false;
        }
        final List<Player> team = teamOf(leader);
        if ((team.size() != q.members().size()) || !(q.allies() ? alliesAllowed(team.size(), q.size()) : sizeAllowed(team.size()))) {
            return false;
        }
        for (Player m : team) {
            if (!q.members().contains(m.getObjectId()) || !ready(m)) {
                return false;
            }
        }
        return true;
    }

    private void dropParty(int leaderId, boolean notify) {
        for (MatchQueue pq : partyQueues.values()) {
            pq.leave(leaderId);
        }
        final QueuedParty q = queuedParties.remove(leaderId);
        if (notify && (q != null)) {
            for (int id : q.members()) {
                final Player m = World.getPlayer(id);
                if ((m != null) && m.isOnline()) {
                    m.sendMessage(ctx.i18n().get(m, "arena.party.dropped"));
                }
            }
            ctx.log().info("party queue: party of leader " + leaderId + " changed, removed from the queue");
        }
    }

    void leave(Player p) {
        if (queue.leave(p.getObjectId())) {
            p.sendMessage(ctx.i18n().get(p, "arena.queue.left"));
            return;
        }
        for (QueuedParty q : queuedParties.values()) {
            if (q.members().contains(p.getObjectId())) {
                dropParty(q.leader(), true);
                return;
            }
        }
        p.sendMessage(ctx.i18n().get(p, inMatch(p) ? "arena.queue.inMatch" : "arena.queue.notIn"));
    }

    /** GM: start a 1x1 match of two online players at once. */
    boolean force(Player a, Player b) {
        if ((a == null) || (b == null) || (a == b) || inMatch(a) || inMatch(b) || (zone == null)) {
            return false;
        }
        unqueue(List.of(a, b));
        create(Mode.SOLO, List.of(a), List.of(b));
        return true;
    }

    /** GM: start a party match of the teams of two players (their parties, or each alone), any size, at once. */
    boolean forceParty(Player a, Player b) {
        return forceParty(a, b, null);
    }

    boolean forceParty(Player a, Player b, String map) {
        if ((a == null) || (b == null) || (zone == null)) {
            return false;
        }
        final List<Player> ta = teamOf(a);
        final List<Player> tb = teamOf(b);
        for (Player p : ta) {
            if (tb.contains(p) || inMatch(p)) {
                return false;
            }
        }
        for (Player p : tb) {
            if (inMatch(p)) {
                return false;
            }
        }
        unqueue(ta);
        unqueue(tb);
        create(Mode.PARTY, ta, tb, Set.of(), map);
        return true;
    }

    private void unqueue(List<Player> players) {
        for (Player p : players) {
            queue.leave(p.getObjectId());
            for (QueuedParty q : queuedParties.values()) {
                if (q.members().contains(p.getObjectId())) {
                    dropParty(q.leader(), false);
                }
            }
        }
    }

    // ---------- events ----------

    void onDeath(Player p) {
        final Match m = byPlayer.get(p.getObjectId());
        if ((m != null) && p.hasSummon()) {
            p.getSummon().unSummon(p); // a fallen fighter's summon leaves with him: summons never keep a team in the round
        }
        if ((m != null) && (m.phase == Phase.FIGHT)) {
            checkRound(m);
        }
    }

    void onLogout(Player p) {
        queue.leave(p.getObjectId());
        for (QueuedParty q : queuedParties.values()) {
            if (q.members().contains(p.getObjectId())) {
                dropParty(q.leader(), true);
            }
        }
        final Match m = byPlayer.get(p.getObjectId());
        if (m != null) {
            synchronized (this) {
                markOut(m, p.getObjectId(), false);
                afterOut(m);
            }
        }
    }

    // ---------- tick ----------

    synchronized void tick() {
        final long now = System.currentTimeMillis();
        for (Match m : matches) {
            try {
                step(m, now);
                if (m.bot) {
                    markBots(m, now);
                }
            } catch (RuntimeException e) {
                ctx.log().warn("match " + m.label(0) + " vs " + m.label(1) + " failed, ending it", e);
                release(m);
            }
        }
        final int max = ctx.config().getInt("MaxMatches");
        while ((zone != null) && (matches.size() < max)) {
            final int[] pair = queue.pollPair(id -> ready(World.getPlayer(id)), id -> rating.rating(id, false), id -> rating.window(queue.joinedAt(id), now));
            if (pair == null) {
                break;
            }
            create(Mode.SOLO, List.of(World.getPlayer(pair[0])), List.of(World.getPlayer(pair[1])));
        }
        // parties that changed leave the queue at once (not only when a pair is formed)
        for (Integer leader : new ArrayList<>(queuedParties.keySet())) {
            if (!partyValid(leader)) {
                dropParty(leader, true);
            }
        }
        for (MatchQueue pq : partyQueues.values()) {
            while ((zone != null) && (matches.size() < max)) {
                final int[] pair = pq.pollPair(id -> partyValid(id) && !botFilling.contains(id), this::partyRating, id -> rating.window(pq.joinedAt(id), now));
                if (pair == null) {
                    break;
                }
                final QueuedParty qa = queuedParties.get(pair[0]);
                final QueuedParty qb = queuedParties.get(pair[1]);
                if (((qa != null) && qa.allies()) || ((qb != null) && qb.allies())) {
                    // one side (or both) gets bot allies: the match starts when they are in
                    final boolean aAllies = (qa != null) && qa.allies();
                    final int lead = aAllies ? pair[0] : pair[1];
                    final int rival = aAllies ? pair[1] : pair[0];
                    final String why = startFilled(World.getPlayer(lead), World.getPlayer(rival), (aAllies ? qa : qb).size(), "party queue", null);
                    if (why != null) {
                        ctx.log().info("ally match not started: " + why);
                        dropParty(pair[0], true);
                        dropParty(pair[1], true);
                    }
                    continue;
                }
                final List<Player> a = teamOf(World.getPlayer(pair[0]));
                final List<Player> b = teamOf(World.getPlayer(pair[1]));
                queuedParties.remove(pair[0]);
                queuedParties.remove(pair[1]);
                create(Mode.PARTY, a, b);
            }
        }
        fillWithBots(now, max);
    }

    private void create(Mode mode, List<Player> a, List<Player> b) {
        create(mode, a, b, Set.of(), null);
    }

    /** @param botIds object ids of the bots in either team (empty = no bots; any bot = never rated) */
    private Match create(Mode mode, List<Player> a, List<Player> b, Set<Integer> botIds, String forcedMap) {
        final int found = ctx.config().getInt("FoundSeconds");
        final Match m = new Match(mode, a, b, ctx.config().getInt("Rounds"), System.currentTimeMillis(), found);
        m.map = chooseMap(mode, a, b, forcedMap);
        if (!botIds.isEmpty()) {
            m.bot = true;
            m.bots.addAll(botIds);
        }
        for (int s = 0; s < 2; s++) {
            for (int id : m.ids[s]) {
                byPlayer.put(id, m);
            }
        }
        matches.add(m);
        if ((mode == Mode.PARTY) && m.bot) {
            // fixes2: in a party match with bots each side is one real party (players + bot allies; the bot team)
            for (int side = 0; side < 2; side++) {
                formParty(m, side);
            }
        }
        for (int s = 0; s < 2; s++) {
            for (Player p : m.active(s)) {
                p.sendMessage(ctx.i18n().get(p, "arena.match.found", m.label(1 - s), found));
            }
        }
        screen(m, ctx.i18n().get(a.get(0), "arena.screen.found"));
        ctx.log().info((mode == Mode.PARTY ? "party" : "1x1") + " match found: " + m.label(0) + " vs " + m.label(1) + " on map " + m.map.id() + " (running " + matches.size() + ")");
        return m;
    }

    private void step(Match m, long now) {
        switch (m.phase) {
            case FOUND -> {
                for (int s = 0; s < 2; s++) {
                    for (int i = 0; i < m.ids[s].length; i++) {
                        final Player p = World.getPlayer(m.ids[s][i]);
                        final boolean botOk = (p != null) && m.bots.contains(p.getObjectId()) && p.isOnline();
                        if (!botOk && ((p == null) || !p.isOnline() || p.isDead() || !ArenaLoadout.inLobby(p))) {
                            cancel(m, s, p == null ? "?" : p.getName());
                            return;
                        }
                    }
                }
                if (now >= m.phaseEnds) {
                    enter(m);
                }
            }
            case COUNTDOWN -> {
                if (sweepOut(m)) {
                    return;
                }
                final int left = (int) Math.ceil((m.phaseEnds - now) / 1000.0);
                if ((left > 0) && (left != m.lastAnnounced) && ((left <= 5) || ((left % 5) == 0))) {
                    m.lastAnnounced = left;
                    message(m, new SystemMessage(SystemMessageId.IN_S1_SECOND_S_THE_GAME_WILL_BEGIN).addInt(left));
                }
                if (now >= m.phaseEnds) {
                    fight(m, now);
                }
            }
            case FIGHT -> {
                if (sweepOut(m)) {
                    return;
                }
                final int left = (int) Math.ceil((m.phaseEnds - now) / 1000.0);
                if ((left > 0) && (left != m.lastAnnounced) && ((left == 30) || (left == 10) || (left <= 5))) {
                    m.lastAnnounced = left;
                    message(m, new SystemMessage(SystemMessageId.THE_GAME_WILL_END_IN_S1_SECOND_S).addInt(left));
                }
                if (now >= m.phaseEnds) {
                    endRound(m, MatchScore.byHp(hp(m, 0, false), hp(m, 0, true), hp(m, 1, false), hp(m, 1, true)));
                }
            }
            case BETWEEN -> {
                if (sweepOut(m)) {
                    return;
                }
                if (now >= m.phaseEnds) {
                    if (m.score.finished()) {
                        finish(m);
                    } else {
                        prepareRound(m);
                    }
                }
            }
            case END -> {
                if (now >= m.phaseEnds) {
                    release(m);
                }
            }
        }
    }

    /** Sum of current (alive members) or max HP of a team; out members count as 0 current and full max. */
    private double hp(Match m, int side, boolean max) {
        double sum = 0;
        for (int i = 0; i < m.ids[side].length; i++) {
            final Player p = World.getPlayer(m.ids[side][i]);
            if (p == null) {
                continue;
            }
            if (max) {
                sum += p.getMaxHp();
            } else if (!m.out[side][i] && !p.isDead()) {
                sum += p.getCurrentHp();
            }
        }
        return sum;
    }

    /** Marks members who disconnected, teleported away or left the zone as out. @return true when the match was decided by it */
    private boolean sweepOut(Match m) {
        for (int s = 0; s < 2; s++) {
            for (int i = 0; i < m.ids[s].length; i++) {
                if (m.out[s][i]) {
                    continue;
                }
                final Player p = World.getPlayer(m.ids[s][i]);
                if ((p != null) && p.isTeleporting()) {
                    continue;
                }
                if ((p != null) && p.isOnline() && (p.getInstanceId() != m.instanceId) && (m.phase != Phase.FOUND) && (m.phase != Phase.END)) {
                    // fixes2: a fighter taken out of the match instance is not out of the match: back to his slot. Typically a
                    // dead bot (bots-core presses "To village" 2-40 s after death, sooner than the round ends) or a dead player
                    // who pressed a restart point; stock revives him on arrival, so the next round starts him alive.
                    // Leaving the match on purpose is not possible otherwise (no teleports out, .leave is refused in a match).
                    final ArenaRules.Point back = m.map.member(s, i);
                    ctx.log().info("match: " + p.getName() + " is outside the match instance, brought back");
                    p.setIsPendingRevive(false);
                    p.teleToLocation(back.x(), back.y(), back.z(), back.heading(), m.instanceId);
                    continue;
                }
                if ((p == null) || !p.isOnline() || (p.getInstanceId() != m.instanceId) || (m.map.zoneBounds() && !zone.isInsideZone(p.getX(), p.getY(), p.getZ()))) {
                    markOut(m, m.ids[s][i], true);
                } else if (!m.map.zoneBounds() && !m.map.inside(p.getX(), p.getY(), p.getZ())) {
                    // open dungeon halls have no walls in the instance copy: put the fighter back instead of a forfeit
                    final ArenaRules.Point back = m.map.member(s, i);
                    ctx.log().info("map " + m.map.id() + ": " + p.getName() + " left the bounds at " + p.getX() + "," + p.getY() + "," + p.getZ() + ", put back");
                    p.sendMessage(ctx.i18n().get(p, "arena.map.bounds"));
                    p.teleToLocation(back.x(), back.y(), back.z(), back.heading(), m.instanceId);
                }
            }
        }
        return afterOut(m);
    }

    private void markOut(Match m, int objectId, boolean sendToLobby) {
        final int s = m.side(objectId);
        if (s < 0) {
            return;
        }
        for (int i = 0; i < m.ids[s].length; i++) {
            if ((m.ids[s][i] == objectId) && !m.out[s][i]) {
                m.out[s][i] = true;
                byPlayer.remove(objectId);
                final Player p = World.getPlayer(objectId);
                if ((p != null) && p.hasSummon()) {
                    p.getSummon().unSummon(p);
                }
                if ((p != null) && m.bots.contains(objectId)) {
                    dropBot(p);
                } else if ((p != null) && sendToLobby && p.isOnline()) {
                    if (p.isDead()) {
                        p.doRevive();
                    }
                    p.setImmobilized(false);
                    p.setInvul(false);
                    module.toLobby(p);
                }
                ctx.log().info("match: " + (p == null ? objectId : p.getName()) + " left the match (counts as dead)");
                for (Player o : m.active(s)) {
                    o.sendMessage(ctx.i18n().get(o, "arena.match.memberOut", p == null ? "?" : p.getName()));
                }
            }
        }
    }

    /** After someone went out: whole team out = forfeit; in a fight, a team with nobody alive loses the round. */
    private boolean afterOut(Match m) {
        if (m.phase == Phase.END) {
            return true;
        }
        for (int s = 0; s < 2; s++) {
            if (m.active(s).isEmpty()) {
                forfeit(m, s);
                return true;
            }
        }
        if (m.phase == Phase.FIGHT) {
            return checkRound(m);
        }
        return false;
    }

    /** A team with no living active member loses the round. */
    private boolean checkRound(Match m) {
        for (int s = 0; s < 2; s++) {
            boolean anyAlive = false;
            for (Player p : m.active(s)) {
                if (!p.isDead()) {
                    anyAlive = true;
                    break;
                }
            }
            if (!anyAlive) {
                endRound(m, 1 - s);
                return true;
            }
        }
        return false;
    }

    private void cancel(Match m, int missingSide, String who) {
        matches.remove(m);
        for (int s = 0; s < 2; s++) {
            for (int id : m.ids[s]) {
                byPlayer.remove(id);
                if (m.bots.contains(id)) {
                    dropBot(World.getPlayer(id));
                }
            }
        }
        if (m.bot) {
            ctx.log().info("bot match cancelled before start: " + who + " is not ready");
            return;
        }
        if (m.mode == Mode.SOLO) {
            final Player other = World.getPlayer(m.ids[1 - missingSide][0]);
            if ((other != null) && other.isOnline()) {
                queue.requeueFirst(other.getObjectId());
                other.sendMessage(ctx.i18n().get(other, "arena.match.lost"));
            }
        } else {
            for (Player p : m.active(1 - missingSide)) {
                p.sendMessage(ctx.i18n().get(p, "arena.party.lost"));
            }
        }
        ctx.log().info("match cancelled before start: " + who + " is not ready");
    }

    private void enter(Match m) {
        final Instance instance = InstanceManager.getInstance().createDynamicInstance(ctx.config().getInt("InstanceTemplate"));
        instance.setAllowSummon(!ctx.config().getBoolean(m.mode == Mode.PARTY ? "BlockSummonsParty" : "BlockSummons1x1"));
        m.instanceId = instance.getId();
        instance.setEjectTime(0); // fixes2: a dead fighter stays in the match instance until the round revives him
        m.map = live(m.map);
        ctx.log().info((m.mode == Mode.PARTY ? "party" : "1x1") + " match start: " + m.label(0) + " vs " + m.label(1) + " in instance " + m.instanceId + " on map " + m.map.id());
        prepareRound(m);
        for (Player p : m.all()) {
            final String name = ctx.i18n().get(p, "arena.map." + m.map.id());
            p.sendPacket(new ExShowScreenMessage(ctx.i18n().get(p, "arena.map", name), ExShowScreenMessage.MIDDLE_CENTER, 5000));
            p.sendMessage(ctx.i18n().get(p, "arena.map", name));
        }
    }

    /**
     * Revives a fighter for the next round. Stock doRevive does nothing while the player is teleporting, and a "To village"
     * after death leaves a pending revive that revives him on arrival: clear it and revive once he stands.
     */
    private void reviveForRound(Player p) {
        p.setIsPendingRevive(false);
        if (!p.isDead()) {
            return;
        }
        if (!p.isTeleporting()) {
            p.doRevive();
            return;
        }
        final int id = p.getObjectId();
        ctx.scheduler().schedule("revive-after-teleport", Duration.ofMillis(1000), () -> {
            final Player q = World.getPlayer(id);
            if ((q != null) && q.isDead() && byPlayer.containsKey(id)) {
                q.setIsPendingRevive(false);
                q.doRevive();
                ArenaLoadout.restore(q);
            }
        });
    }

    /** Offset of team member {@code i} from the team start point (members side by side, 80 apart). */
    /** A member's fixed slot on the start line (its index in the team), so being put back goes to the same spot. */
    private static int indexOf(int[] ids, int id, int fallback) {
        for (int k = 0; k < ids.length; k++) {
            if (ids[k] == id) {
                return k;
            }
        }
        return fallback;
    }

    static int memberOffset(int i) {
        return ((i + 1) / 2) * 80 * ((i % 2) == 0 ? 1 : -1);
    }

    private void prepareRound(Match m) {
        for (int s = 0; s < 2; s++) {
            int i = 0;
            for (Player p : m.active(s)) {
                reviveForRound(p);
                if (p.hasSummon()) {
                    p.getSummon().unSummon(p);
                }
                p.abortAttack();
                p.abortCast();
                p.setTarget(null);
                p.stopAllEffects();
                loadout.applyBuffs(p, p);
                p.resetTimeStamps();
                p.resetDisabledSkills();
                p.sendPacket(new SkillCoolTime(p));
                ArenaLoadout.restore(p);
                p.setInvul(true);
                p.setImmobilized(true);
                final ArenaRules.Point at = m.map.member(s, indexOf(m.ids[s], p.getObjectId(), i++));
                p.teleToLocation(at.x(), at.y(), at.z(), at.heading(), m.instanceId);
            }
        }
        m.phase = Phase.COUNTDOWN;
        m.lastAnnounced = -1;
        m.phaseEnds = System.currentTimeMillis() + (ctx.config().getInt("CountdownSeconds") * 1000L);
        final Player any = m.all().isEmpty() ? null : m.all().get(0);
        screen(m, t(any, "arena.round", m.score.nextRound()) + "  " + m.label(0) + " " + m.score.wins(0) + " : " + m.score.wins(1) + " " + m.label(1));
    }

    private void fight(Match m, long now) {
        for (Player p : m.all()) {
            ArenaLoadout.restore(p);
            p.setImmobilized(false);
            p.setInvul(false);
        }
        m.phase = Phase.FIGHT;
        m.roundStart = now;
        m.hesitate.clear();
        m.lastAnnounced = -1;
        m.phaseEnds = now + (ctx.config().getInt("RoundSeconds") * 1000L);
        message(m, new SystemMessage(SystemMessageId.THE_MATCH_HAS_STARTED_FIGHT));
    }

    private void endRound(Match m, int winner) {
        if (m.phase != Phase.FIGHT) {
            return;
        }
        m.score.round(winner);
        for (Player p : m.all()) {
            p.abortAttack();
            p.abortCast();
            p.setInvul(true);
        }
        // death is not a real death: everybody dead is revived once the round is over
        ctx.scheduler().schedule("revive", Duration.ofMillis(1500), () -> {
            for (Player p : m.all()) {
                if (p.isOnline() && p.isDead() && (byPlayer.get(p.getObjectId()) == m)) {
                    p.doRevive();
                    p.setInvul(true);
                    ArenaLoadout.restore(p);
                }
            }
        });
        final int round = m.score.played();
        final Player any = m.all().isEmpty() ? null : m.all().get(0);
        final String text = winner == MatchScore.TIE ? t(any, "arena.round.tie", round, m.score.wins(0), m.score.wins(1)) : t(any, "arena.round.won", round, m.label(winner), m.score.wins(0), m.score.wins(1));
        screen(m, text);
        message(m, text);
        m.phase = Phase.BETWEEN;
        m.phaseEnds = System.currentTimeMillis() + (ctx.config().getInt("BetweenSeconds") * 1000L);
    }

    private void forfeit(Match m, int loser) {
        if (m.phase == Phase.END) {
            return;
        }
        if (m.phase == Phase.FOUND) {
            cancel(m, loser, m.label(loser));
            return;
        }
        m.score.forfeit(loser);
        for (Player o : m.active(1 - loser)) {
            o.sendMessage(ctx.i18n().get(o, "arena.match.forfeit", m.label(loser)));
        }
        ctx.log().info((m.mode == Mode.PARTY ? "party" : "1x1") + " forfeit: " + m.label(loser));
        finish(m);
    }

    private void finish(Match m) {
        m.phase = Phase.END;
        final int winner = m.score.winner();
        for (Player p : m.all()) {
            p.abortAttack();
            p.abortCast();
            p.setInvul(true);
        }
        if (winner == MatchScore.TIE) {
            message(m, new SystemMessage(SystemMessageId.THERE_IS_NO_VICTOR_THE_MATCH_ENDS_IN_A_TIE));
        } else {
            message(m, new SystemMessage(SystemMessageId.CONGRATULATIONS_S1_YOU_WIN_THE_MATCH).addString(m.label(winner)));
            screen(m, m.label(winner) + "  " + m.score.wins(0) + " : " + m.score.wins(1));
        }
        final int back = ctx.config().getInt("ReturnSeconds");
        message(m, new SystemMessage(SystemMessageId.YOU_WILL_BE_MOVED_BACK_TO_TOWN_IN_S1_SECOND_S).addInt(back));
        m.phaseEnds = System.currentTimeMillis() + (back * 1000L);
        final String kind = m.mode == Mode.PARTY ? "party" : "1x1";
        ctx.log().info(kind + " match end: " + m.label(0) + " " + m.score.wins(0) + ":" + m.score.wins(1) + " " + m.label(1) + (winner == MatchScore.TIE ? " tie" : " winner " + m.label(winner)) + (m.score.forfeited() ? " (forfeit)" : ""));
        ctx.metrics().counter(m.mode == Mode.PARTY ? "matchesParty" : "matches1x1").inc();
        store(m, winner);
        final double[] dmg;
        synchronized (m.damage) {
            dmg = m.damage.clone();
        }
        rating.onMatchEnd(m.bot, m.mode == Mode.PARTY, new int[][] { m.ids[0].clone(), m.ids[1].clone() }, new String[] { m.label(0), m.label(1) }, m.ident, winner, m.score.wins(0), m.score.wins(1), m.score.forfeited(), Math.max(0, System.currentTimeMillis() - m.fightFrom), dmg);
    }

    private void release(Match m) {
        matches.remove(m);
        for (int s = 0; s < 2; s++) {
            for (int i = 0; i < m.ids[s].length; i++) {
                if (m.out[s][i]) {
                    continue;
                }
                byPlayer.remove(m.ids[s][i]);
                final Player p = World.getPlayer(m.ids[s][i]);
                if ((p != null) && m.bots.contains(p.getObjectId())) {
                    dropBot(p); // bots never come to the lobby
                } else if ((p != null) && p.isOnline()) {
                    if (p.hasSummon()) {
                        p.getSummon().unSummon(p);
                    }
                    if (p.isDead()) {
                        p.doRevive();
                    }
                    p.setImmobilized(false);
                    p.setInvul(false);
                    ArenaLoadout.restore(p);
                    module.toLobby(p);
                }
            }
        }
        if (m.instanceId > 0) {
            InstanceManager.getInstance().destroyInstance(m.instanceId);
        }
    }

    /** Ends every match at once (module shutdown, //arena stopall): players go to the lobby, no result is stored. */
    synchronized void stopAll() {
        for (Match m : matches) {
            release(m);
        }
    }

    /** Result columns per mode (V002 solo, V003 party), for every member of each team (out members too). */
    static String column(Mode mode, int winner, int side) {
        final String base = winner == MatchScore.TIE ? "draws" : (winner == side ? "wins" : "losses");
        return mode == Mode.PARTY ? "party_" + base : base;
    }

    private void store(Match m, int winner) {
        final String table = ctx.db().table("player");
        final int[][] ids = { m.ids[0].clone(), m.ids[1].clone() };
        final Mode mode = m.mode;
        final boolean vsBots = m.bot;
        final Set<Integer> botIds = Set.copyOf(m.bots);
        ctx.scheduler().schedule("match-result", Duration.ZERO, () -> {
            for (int s = 0; s < 2; s++) {
                final String col = vsBots ? botColumn(winner, s) : column(mode, winner, s);
                for (int id : ids[s]) {
                    if (botIds.contains(id)) {
                        continue; // bots (enemies or allies): no counters
                    }
                    try {
                        ctx.db().update("UPDATE " + table + " SET " + col + " = " + col + " + 1 WHERE char_id = ?", id);
                    } catch (Exception e) {
                        ctx.log().warn("match result not stored: " + e.getMessage());
                    }
                }
            }
        });
    }

    private void message(Match m, SystemMessage sm) {
        for (Player p : m.all()) {
            p.sendPacket(sm);
        }
    }

    private void message(Match m, String text) {
        for (Player p : m.all()) {
            p.sendMessage(text);
        }
    }

    private void screen(Match m, String text) {
        final ExShowScreenMessage msg = new ExShowScreenMessage(text, 4000);
        for (Player p : m.all()) {
            p.sendPacket(msg);
        }
    }

    private String t(Player p, String key, Object... args) {
        return p == null ? ctx.i18n().get("ru", key, args) : ctx.i18n().get(p, key, args);
    }

    // ---------- E6: bots ----------

    /** Column of the separate bot counters (V005) for the live side: bot_wins / bot_losses / bot_draws. */
    static String botColumn(int winner, int side) {
        return winner == MatchScore.TIE ? "bot_draws" : (winner == side ? "bot_wins" : "bot_losses");
    }

    boolean isMatchBot(Player p) {
        final Match m = p == null ? null : byPlayer.get(p.getObjectId());
        return (m != null) && m.bots.contains(p.getObjectId());
    }

    /** Difficulty: a share of the bot's hits does no damage (BotMissPercent); the attacker may be the bot's summon. */
    boolean botMiss(org.l2jmobius.gameserver.entity.actor.Creature attacker) {
        final Player a = attacker == null ? null : attacker.asPlayer();
        if ((a == null) || !isMatchBot(a)) {
            return false;
        }
        final int miss = ctx.config().getInt("BotMissPercent");
        return (miss > 0) && (rnd.nextInt(100) < miss);
    }

    /**
     * Makes side {@code side} one party: the leader is the leader of an existing party of a real member, else the first real
     * member, else the first bot. Members of another party leave it first. A side of one stays alone.
     */
    private void formParty(Match m, int side) {
        final List<Player> members = new ArrayList<>();
        for (int id : m.ids[side]) {
            final Player p = World.getPlayer(id);
            if ((p != null) && p.isOnline()) {
                members.add(p);
            }
        }
        if (members.size() < 2) {
            return;
        }
        Player leader = null;
        for (Player p : members) {
            if (!m.bots.contains(p.getObjectId()) && p.isInParty() && p.getParty().isLeader(p)) {
                leader = p;
                break;
            }
        }
        for (Player p : members) {
            if ((leader == null) && !m.bots.contains(p.getObjectId())) {
                leader = p;
            }
        }
        if (leader == null) {
            leader = members.get(0);
        }
        Party party = leader.getParty();
        if (party == null) {
            party = new Party(leader, org.l2jmobius.gameserver.entity.groups.PartyDistributionType.FINDERS_KEEPERS);
            leader.setParty(party);
        }
        for (Player p : members) {
            if ((p == leader) || (p.getParty() == party)) {
                continue;
            }
            if (p.isInParty()) {
                p.leaveParty();
            }
            if (!party.getMembers().contains(p)) {
                p.joinParty(party);
            }
        }
        ctx.log().info("party match: side " + side + " is one party of " + party.getMemberCount() + ", leader " + leader.getName());
    }

    /** Before a bot of the match is logged out: it leaves its party, so the players' party is not broken by the logout. */
    private void leaveBotParty(Player p) {
        if ((p != null) && p.isInParty()) {
            p.leaveParty();
        }
    }

    private void dropBot(Player p) {
        final BotSupply b = bots;
        if ((p == null) || (b == null)) {
            return;
        }
        if (p.hasSummon()) {
            p.getSummon().unSummon(p);
        }
        leaveBotParty(p);
        b.despawn(p);
    }

    /** Tells every bot of the match whom it fights and whether it may act (reaction time, hesitation, countdown). */
    private void markBots(Match m, long now) {
        final BotSupply b = bots;
        if (b == null) {
            return;
        }
        final int reaction = ctx.config().getInt("BotReactionMs");
        final int hesitatePct = ctx.config().getInt("BotHesitatePercent");
        final int hesitateMs = ctx.config().getInt("BotHesitateMs");
        for (int s = 0; s < 2; s++) {
            final Set<Integer> enemies = new java.util.HashSet<>();
            for (int i = 0; i < m.ids[1 - s].length; i++) {
                if (!m.out[1 - s][i]) {
                    enemies.add(m.ids[1 - s][i]);
                }
            }
            for (Player p : m.active(s)) {
                if (!m.bots.contains(p.getObjectId())) {
                    continue;
                }
                final boolean fighting = m.phase == Phase.FIGHT;
                long until = m.hesitate.getOrDefault(p.getObjectId(), 0L);
                if (fighting && (now >= until) && (now >= (m.roundStart + reaction)) && (hesitatePct > 0) && (rnd.nextInt(100) < hesitatePct)) {
                    until = now + hesitateMs;
                    m.hesitate.put(p.getObjectId(), until);
                }
                b.mark(p, m.instanceId > 0 ? m.instanceId : p.getObjectId(), enemies, BotRules.acts(fighting, now, m.roundStart, reaction, until));
            }
        }
    }

    private List<Integer> botPool() {
        return BotRules.pool(ctx.config().getString("BotClasses"), Loadouts.classes());
    }

    /** Fills queues that waited longer than BotFillSeconds with bot opponents. */
    private void fillWithBots(long now, int max) {
        final BotSupply b = bots;
        if ((b == null) || (zone == null) || !ctx.config().getBoolean("BotsEnabled")) {
            return;
        }
        final long wait = ctx.config().getInt("BotFillSeconds") * 1000L;
        final int cap = ctx.config().getInt("BotMaxInWorld");
        for (int id : queue.ids()) {
            final long at = queue.joinedAt(id);
            if ((at < 0) || ((now - at) < wait) || botFilling.contains(id) || ((matches.size() + botFilling.size()) >= max) || ((b.inWorld() + 1) > cap)) {
                continue;
            }
            final Player p = World.getPlayer(id);
            if (!ready(p)) {
                continue;
            }
            startBotMatch(p, false, "queue " + ((now - at) / 1000) + "s");
        }
        for (Map.Entry<Integer, MatchQueue> e : partyQueues.entrySet()) {
            for (int leader : e.getValue().ids()) {
                final long at = e.getValue().joinedAt(leader);
                if ((at < 0) || ((now - at) < wait) || botFilling.contains(leader) || ((matches.size() + botFilling.size()) >= max) || ((b.inWorld() + e.getKey()) > cap)) {
                    continue;
                }
                if (partyValid(leader)) {
                    final QueuedParty q = queuedParties.get(leader);
                    if ((q != null) && q.allies()) {
                        final String why = startFilled(World.getPlayer(leader), null, q.size(), "ally queue " + ((now - at) / 1000) + "s", null);
                        if (why != null) {
                            ctx.log().info("ally match for leader " + leader + " not started yet: " + why);
                        }
                    } else {
                        startBotMatch(World.getPlayer(leader), true, "party queue " + ((now - at) / 1000) + "s");
                    }
                }
            }
        }
    }

    /**
     * Logs in bot opponents for the player (1x1) or his team (party) and starts the match when they are in. Also //arena bot.
     * @return null when started, else why not
     */
    String startBotMatch(Player p, boolean party, String why) {
        return startBotMatch(p, party, why, null);
    }

    String startBotMatch(Player p, boolean party, String why, String map) {
        final BotSupply b = bots;
        if (b == null) {
            return "bots are off (bots-core not running)";
        }
        if ((p == null) || (zone == null)) {
            return "no player or no match zone";
        }
        final List<Player> team = party ? teamOf(p) : List.of(p);
        final int size = team.size();
        final List<Integer> classes = party ? BotRules.team(size, botPool(), rnd) : BotRules.team(1, botPool(), rnd);
        if (classes.size() != size) {
            return "no classes for bots";
        }
        if (!botFilling.add(p.getObjectId())) {
            return "bots for " + p.getName() + " are already coming";
        }
        final ArenaRules.Point at = ArenaRules.parsePoint(ctx.config().getString("StartB"));
        ctx.log().info("bot fill: " + p.getName() + (party ? " (party of " + size + ")" : "") + " after " + why + ", classes " + classes);
        b.spawn(classes, at.x(), at.y(), at.z(), ctx.config().getInt("BotLevel"), loadout::equipBot, list -> {
            synchronized (this) {
                botFilling.remove(p.getObjectId());
                final List<Player> nowTeam = party ? teamOf(p) : List.of(p);
                final boolean stillReady = p.isOnline() && !inMatch(p) && (party ? (nowTeam.size() == size) && nowTeam.stream().allMatch(this::readyOrQueued) : readyOrQueued(p));
                if ((list.size() != size) || !stillReady) {
                    ctx.log().info("bot fill for " + p.getName() + " dropped (" + list.size() + "/" + size + " bots, player ready " + stillReady + ")");
                    for (Player bot : list) {
                        b.despawn(bot);
                    }
                    return;
                }
                if (party) {
                    dropParty(p.getObjectId(), false);
                } else {
                    queue.leave(p.getObjectId());
                }
                final Match m = create(party ? Mode.PARTY : Mode.SOLO, nowTeam, list, idsOf(list), map);
                for (Player bot : list) {
                    b.mark(bot, bot.getObjectId(), Set.of(), false);
                }
                ctx.log().info("bot match: " + m.label(0) + " vs bots " + m.label(1) + " on map " + m.map.id() + " (never rated)");
                ctx.metrics().counter("botMatches").inc();
            }
        });
        return null;
    }

    private static Set<Integer> idsOf(List<Player> list) {
        final Set<Integer> out = new java.util.HashSet<>();
        for (Player p : list) {
            out.add(p.getObjectId());
        }
        return out;
    }

    /**
     * Party match of {@code size} where bots fill the missing places: allies in the leader's team, and the enemy team (a real
     * party of {@code rivalLeader}, filled as well if it is short, or all bots when null). Never rated.
     * @return null when the bots are coming, else why not
     */
    String startFilled(Player leader, Player rivalLeader, int size, String why, String map) {
        final BotSupply b = bots;
        if (b == null) {
            return "bots are off (bots-core not running)";
        }
        if ((leader == null) || (zone == null)) {
            return "no player or no match zone";
        }
        final List<Player> teamA = teamOf(leader);
        final List<Player> teamB = rivalLeader == null ? List.of() : teamOf(rivalLeader);
        final int needA = size - teamA.size();
        final int needB = size - teamB.size();
        if ((needA < 0) || (needB < 0) || (size > ctx.config().getInt("PartyMaxSize")) || (size < 2)) {
            return "size " + size + " does not fit the teams (" + teamA.size() + ", " + teamB.size() + ")";
        }
        final int need = needA + needB;
        if (need == 0) {
            return "no bots needed";
        }
        if ((b.inWorld() + need) > ctx.config().getInt("BotMaxInWorld")) {
            return "BotMaxInWorld reached (" + b.inWorld() + " + " + need + ")";
        }
        final List<Integer> classes = BotRules.team(need, botPool(), rnd);
        if (classes.size() != need) {
            return "no classes for bots";
        }
        if (!botFilling.add(leader.getObjectId())) {
            return "bots for " + leader.getName() + " are already coming";
        }
        if (rivalLeader != null) {
            botFilling.add(rivalLeader.getObjectId());
        }
        final int sizeA = teamA.size();
        final int sizeB = teamB.size();
        final ArenaRules.Point at = ArenaRules.parsePoint(ctx.config().getString("StartB"));
        ctx.log().info("ally fill: " + leader.getName() + " (" + sizeA + " + " + needA + " bot allies) vs " + (rivalLeader == null ? needB + " bots" : rivalLeader.getName() + " (" + sizeB + " + " + needB + " bots)") + " after " + why + ", classes " + classes);
        b.spawn(classes, at.x(), at.y(), at.z(), ctx.config().getInt("BotLevel"), loadout::equipBot, list -> {
            synchronized (this) {
                botFilling.remove(leader.getObjectId());
                if (rivalLeader != null) {
                    botFilling.remove(rivalLeader.getObjectId());
                }
                final List<Player> nowA = teamOf(leader);
                final List<Player> nowB = rivalLeader == null ? List.of() : teamOf(rivalLeader);
                final boolean okA = leader.isOnline() && (nowA.size() == sizeA) && nowA.stream().allMatch(this::readyOrQueued);
                final boolean okB = (rivalLeader == null) || (rivalLeader.isOnline() && (nowB.size() == sizeB) && nowB.stream().allMatch(this::readyOrQueued));
                if ((list.size() != need) || !okA || !okB) {
                    ctx.log().info("ally fill for " + leader.getName() + " dropped (" + list.size() + "/" + need + " bots, teams ready " + okA + "/" + okB + ")");
                    for (Player bot : list) {
                        b.despawn(bot);
                    }
                    dropParty(leader.getObjectId(), true);
                    if (rivalLeader != null) {
                        dropParty(rivalLeader.getObjectId(), true);
                    }
                    return;
                }
                dropParty(leader.getObjectId(), false);
                if (rivalLeader != null) {
                    dropParty(rivalLeader.getObjectId(), false);
                }
                final List<Player> a = new ArrayList<>(nowA);
                a.addAll(list.subList(0, needA));
                final List<Player> bt = new ArrayList<>(nowB);
                bt.addAll(list.subList(needA, list.size()));
                final Match m = create(Mode.PARTY, a, bt, idsOf(list), map);
                for (Player bot : list) {
                    b.mark(bot, bot.getObjectId(), Set.of(), false);
                }
                ctx.log().info("ally match: " + m.label(0) + " (" + sizeA + " + " + needA + " bot allies) vs " + m.label(1) + " (" + sizeB + " + " + needB + " bots) on map " + m.map.id() + " (never rated)");
                ctx.metrics().counter("botMatches").inc();
                ctx.metrics().counter("allyMatches").inc();
            }
        });
        return null;
    }

    /** Ready for a match, ignoring that the player is still in a queue (the queue entry is dropped when the bots are in). */
    private boolean readyOrQueued(Player p) {
        return (p != null) && p.isOnline() && !p.isDead() && ArenaLoadout.inLobby(p) && ArenaLoadout.thirdClass(p) && hasArenaWeapon(p) && !inMatch(p);
    }

    String status() {
        final StringBuilder sb = new StringBuilder("queue 1x1=" + queue.size() + ", parties=" + partiesWaiting() + ", matches=" + matches.size() + ", bots in world=" + (bots == null ? "off" : String.valueOf(bots.inWorld())));
        for (Match m : matches) {
            sb.append("; ").append(m.mode).append(' ').append(m.label(0)).append(' ').append(m.score.wins(0)).append(':').append(m.score.wins(1)).append(' ').append(m.label(1)).append(' ').append(m.phase);
        }
        return sb.toString();
    }
}
