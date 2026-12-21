package org.l2start.modules.arena;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.l2jmobius.gameserver.data.xml.SkillData;
import org.l2jmobius.gameserver.data.xml.SkillTreeData;
import org.l2jmobius.gameserver.entity.actor.Creature;
import org.l2jmobius.gameserver.entity.actor.Npc;
import org.l2jmobius.gameserver.entity.actor.Player;
import org.l2jmobius.gameserver.entity.actor.enums.player.PlayerClass;
import org.l2jmobius.gameserver.entity.item.enums.ItemProcessType;
import org.l2jmobius.gameserver.entity.item.instance.Item;
import org.l2jmobius.gameserver.entity.zone.ZoneId;
import org.l2jmobius.gameserver.mechanics.skill.Skill;
import org.l2jmobius.gameserver.mechanics.skill.holders.SkillLearn;
import org.l2jmobius.gameserver.network.serverpackets.ExAutoSoulShot;
import org.l2jmobius.gameserver.network.serverpackets.NpcHtmlMessage;
import org.l2jmobius.gameserver.network.serverpackets.ShortcutInit;
import org.l2start.platform.api.ModuleContext;

/** Stage E2: Arena Manager dialogs and actions (class, gear, buffs, restore, shots). Everything only in the lobby (peace zone). */
final class ArenaLoadout {
    static final Set<Integer> ISSUED = Loadouts.issuedItems();
    static final Set<Integer> GEAR = Loadouts.gearItems();

    private final ModuleContext ctx;

    ArenaLoadout(ModuleContext ctx) {
        this.ctx = ctx;
    }

    static boolean inLobby(Player p) {
        return p.isInsideZone(ZoneId.PEACE);
    }

    static boolean thirdClass(Player p) {
        return Loadouts.classes().contains(p.getPlayerClass().getId());
    }

    // ---------- pages ----------

    void main(Npc npc, Player p) {
        final NpcHtmlMessage msg = new NpcHtmlMessage(npc.getObjectId());
        msg.setFile(p, ctx.resources().html(ArenaModule.MANAGER_NPC_ID + ".htm"));
        msg.replace("%objectId%", String.valueOf(npc.getObjectId()));
        msg.replace("%class%", Loadouts.name(p.getPlayerClass().getId()));
        p.sendPacket(msg);
    }

    private void page(Npc npc, Player p, String body) {
        final String html = "<html><title>Arena Manager</title><body>" + body + "<br><center><a action=\"bypass -h npc_" + npc.getObjectId() + "_arena main\">Назад</a></center></body></html>";
        final NpcHtmlMessage msg = new NpcHtmlMessage(npc.getObjectId());
        msg.setHtml(html);
        p.sendPacket(msg);
    }

    private void info(Npc npc, Player p, String text) {
        page(npc, p, "<center><font color=\"LEVEL\">Arena Manager</font></center><br>" + text + "<br>");
    }

    void classes(Npc npc, Player p) {
        final StringBuilder sb = new StringBuilder("<center><font color=\"LEVEL\">Выбор профессии</font></center><br>");
        sb.append("Сейчас: <font color=\"LEVEL\">").append(Loadouts.name(p.getPlayerClass().getId())).append("</font><br>");
        sb.append("Профессии вашей расы (другую расу даёт новый персонаж):<br>");
        for (int id : Loadouts.classesOfRace(p.getRace().name())) {
            sb.append("<a action=\"bypass -h npc_").append(npc.getObjectId()).append("_arena class ").append(id).append("\">").append(Loadouts.name(id)).append("</a><br1>");
        }
        sb.append("<br><font color=\"808080\">Смена профессии снимает снаряжение арены.</font>");
        page(npc, p, sb.toString());
    }

    void kits(Npc npc, Player p) {
        if (!thirdClass(p)) {
            info(npc, p, "Сначала выберите профессию.");
            return;
        }
        final int classId = p.getPlayerClass().getId();
        final StringBuilder sb = new StringBuilder("<center><font color=\"LEVEL\">Снаряжение: ").append(Loadouts.name(classId)).append("</font></center><br>");
        sb.append("S-грейд +").append(enchant()).append(", бижутерия Tateossian. Прежний комплект арены будет заменён.<br><br>");
        final List<Loadouts.Kit> kits = Loadouts.kits(classId);
        for (int i = 0; i < kits.size(); i++) {
            sb.append("<a action=\"bypass -h npc_").append(npc.getObjectId()).append("_arena kit ").append(i).append("\">").append(kits.get(i).name()).append("</a><br1>");
        }
        page(npc, p, sb.toString());
    }

    // ---------- actions ----------

    private boolean lobbyOnly(Npc npc, Player p) {
        if (inLobby(p) && !p.isInOlympiadMode() && !p.isDead()) {
            return true;
        }
        info(npc, p, "Это доступно только в лобби арены.");
        return false;
    }

    private int enchant() {
        return ctx.config().getInt("GearEnchant");
    }

    void changeClass(Npc npc, Player p, int classId) {
        if (!lobbyOnly(npc, p)) {
            return;
        }
        if (!Loadouts.classesOfRace(p.getRace().name()).contains(classId)) {
            info(npc, p, "Эта профессия недоступна вашей расе.");
            return;
        }
        if (p.getPlayerClass().getId() == classId) {
            info(npc, p, "У вас уже эта профессия.");
            return;
        }
        if (p.isSubClassActive()) {
            info(npc, p, "Сначала вернитесь на основной класс.");
            return;
        }
        if (p.hasSummon()) {
            p.getSummon().unSummon(p);
        }
        removeGear(p);
        final int before = p.getAllSkills().size();
        final PlayerClass oldClass = p.getPlayerClass();
        p.setPlayerClass(classId); // stock: template, hennas, rewardSkills (only what the global AutoLearn* keys allow)
        p.setBaseClass(PlayerClass.getPlayerClass(classId));
        final int[] changed = relearn(p, oldClass);
        p.setCurrentCp(p.getMaxCp());
        p.setCurrentHpMp(p.getMaxHp(), p.getMaxMp());
        p.sendSkillList();
        p.sendPacket(new ShortcutInit(p));
        p.broadcastUserInfo();
        p.storeMe();
        ctx.metrics().counter("classChanges").inc();
        ctx.log().info("class: " + p.getName() + " -> " + classId + ", skills " + before + " -> " + p.getAllSkills().size() + " (removed " + changed[0] + " of the old class, learned " + changed[1] + ")");
        kits(npc, p);
    }

    /**
     * Skills after a class change, independent of the global AutoLearn* keys: drops what the new class (and its
     * 1st/2nd profession chain) may not have, then learns every skill of the complete class tree up to the player's
     * level, including the ones stock gives for a spellbook (AutoLearnSkillsWithoutItems=False skipped ~50 of every
     * mage's skills and 2-16 of every fighter's, and a missing level 1 blocks all higher levels). Only removed skills
     * lose their shortcuts; kept ones stay on the bar. Stored in character_skills, so they survive a relog.
     * Only skills of the old class tree are candidates for removal: item, armor set, clan, noble and hero skills are untouched.
     * @param oldClass the class before the change (null = only learn, e.g. the login repair)
     * @return { removed, learned }
     */
    static int[] relearn(Player p, PlayerClass oldClass) {
        int removed = 0;
        final Set<Integer> oldIds = new java.util.HashSet<>();
        if (oldClass != null) {
            for (SkillLearn l : SkillTreeData.getInstance().getCompleteClassSkillTree(oldClass).values()) {
                oldIds.add(l.getSkillId());
            }
        }
        for (Skill s : new ArrayList<>(p.getAllSkills())) {
            if (oldIds.contains(s.getId()) && !SkillTreeData.getInstance().isSkillAllowed(p, s)) {
                p.removeSkill(s, true, true);
                removed++;
            }
        }
        final int learned = p.giveAvailableSkills(false, true, true);
        return new int[] { removed, learned };
    }

    void giveKit(Npc npc, Player p, int index) {
        if (!lobbyOnly(npc, p)) {
            return;
        }
        if (!thirdClass(p)) {
            info(npc, p, "Сначала выберите профессию.");
            return;
        }
        final List<Loadouts.Kit> kits = Loadouts.kits(p.getPlayerClass().getId());
        if ((index < 0) || (index >= kits.size())) {
            return;
        }
        removeGear(p);
        final int enchant = enchant();
        for (int id : kits.get(index).items()) {
            final Item it = p.addItem(ItemProcessType.REWARD, id, 1, enchant, npc, false);
            if ((it != null) && it.isEquipable() && !it.isEquipped()) {
                p.useEquippableItem(it, true);
            }
        }
        shots(p, true);
        p.sendItemList(false);
        p.broadcastUserInfo();
        ctx.metrics().counter("kits").inc();
        info(npc, p, "Выдан комплект: <font color=\"LEVEL\">" + kits.get(index).name() + "</font>.<br>Заряды пополняются сами.");
    }

    /**
     * E6: arms a bot like a player at the Arena Manager: the olympiad gear it came with is destroyed, a random arena S set of its
     * class (+GearEnchant) is put on, shots topped up and auto-used, lobby buffs and full HP/MP/CP.
     */
    void equipBot(Player p) {
        for (Item it : new ArrayList<>(p.getInventory().getItems())) {
            if (it.isEquipable() || ((it.getEtcItem() != null) && !Loadouts.issuedItems().contains(it.getId()))) {
                if (it.isEquipped()) {
                    p.getInventory().unEquipItemInSlot(it.getLocationSlot());
                }
                p.destroyItem(ItemProcessType.DESTROY, it, null, false);
            }
        }
        final List<Loadouts.Kit> kits = Loadouts.kits(p.getPlayerClass().getId());
        if (!kits.isEmpty()) {
            final int enchant = enchant();
            for (int id : kits.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(kits.size())).items()) {
                final Item it = p.addItem(ItemProcessType.REWARD, id, 1, enchant, null, false);
                if ((it != null) && it.isEquipable() && !it.isEquipped()) {
                    p.useEquippableItem(it, true);
                }
            }
        }
        shots(p, true);
        p.stopAllEffects();
        applyBuffs(p, p);
        restore(p);
        p.broadcastUserInfo();
    }

    /** Destroys the arena gear (equipped or not) of the player. */
    void removeGear(Player p) {
        for (Item it : new ArrayList<>(p.getInventory().getItems())) {
            if (GEAR.contains(it.getId())) {
                if (it.isEquipped()) {
                    p.getInventory().unEquipItemInSlot(it.getLocationSlot());
                }
                p.destroyItem(ItemProcessType.DESTROY, it, null, false);
            }
        }
    }

    void buffs(Npc npc, Player p, String profile) {
        if (!lobbyOnly(npc, p)) {
            return;
        }
        final Loadouts.Profile pr;
        try {
            pr = Loadouts.Profile.valueOf(profile);
        } catch (IllegalArgumentException e) {
            return;
        }
        applyPack(npc, p, Loadouts.buffs(pr));
        restore(p);
        ctx.metrics().counter("buffs").inc();
        main(npc, p);
    }

    void heal(Npc npc, Player p) {
        if (!lobbyOnly(npc, p)) {
            return;
        }
        restore(p);
        main(npc, p);
    }

    /** The standard buffs of the player's class profile (lobby buffs), cast by {@code caster}. */
    void applyBuffs(Creature caster, Player p) {
        applyPack(caster, p, Loadouts.buffs(Loadouts.profile(p.getPlayerClass().getId())));
    }

    /** Applies a Loadouts pack with {@code DefenseBuffSeconds} (default 1 hour). */
    private void applyPack(Creature caster, Creature target, int[][] pack) {
        final int seconds = ArenaBuffs.seconds(ctx.config().getInt("DefenseBuffSeconds"));
        for (int[] b : pack) {
            final Skill s = SkillData.getInstance().getSkill(b[0], b[1]);
            if (s != null) {
                s.applyEffects(caster, target, false, seconds);
            }
        }
    }

    static void restore(Player p) {
        p.setCurrentCp(p.getMaxCp());
        p.setCurrentHpMp(p.getMaxHp(), p.getMaxMp());
    }

    /** Keeps soulshots / blessed spiritshots (and arrows for archers) topped up and the auto-use on. */
    void shots(Player p, boolean force) {
        if (!thirdClass(p) || p.isDead()) {
            return;
        }
        final int min = ctx.config().getInt("ShotsMin");
        final int max = ctx.config().getInt("ShotsMax");
        boolean added = false;
        for (int id : Loadouts.SHOTS) {
            added |= topUp(p, id, min, max);
        }
        if (Loadouts.archer(p.getPlayerClass().getId())) {
            added |= topUp(p, Loadouts.SHINING_ARROW, min, max);
        }
        for (int id : Loadouts.SHOTS) {
            if (!p.getAutoSoulShot().contains(id)) {
                p.addAutoSoulShot(id);
                p.sendPacket(new ExAutoSoulShot(id, 1));
                added = true;
            }
        }
        if (added || force) {
            p.rechargeShots(true, true);
        }
    }

    private static boolean topUp(Player p, int itemId, int min, int max) {
        final Item it = p.getInventory().getItemByItemId(itemId);
        final long have = it == null ? 0 : it.getCount();
        if (have >= min) {
            return false;
        }
        p.addItem(ItemProcessType.REWARD, itemId, (int) (max - have), null, false);
        return true;
    }
}
