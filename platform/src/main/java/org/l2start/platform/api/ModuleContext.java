package org.l2start.platform.api;

/** Everything a module may use. Registrations made through it are owned by the module and undone on disable. */
public interface ModuleContext {
    ModuleInfo self();

    ModuleLog log();

    ModuleConfig config();

    ModuleEvents events();

    ModuleHandlers handlers();

    ModuleScheduler scheduler();

    ModuleDatabase db();

    ModuleResources resources();

    ModuleI18n i18n();

    ServiceRegistry services();

    ModuleMetrics metrics();

    /**
     * Since API 1.2. Declares which players are bots (see {@link BotPresence}); one provider per server.
     * Removed automatically when the module is disabled, degraded or stopped.
     * @throws IllegalStateException when another module already provides it
     */
    void botPresence(BotPresence presence);

    /**
     * Since API 1.2. An action run when the module is disabled, degraded, rolled back or stopped
     * (after onShutdown), newest first, like every other registration. For state the module put into
     * the world itself (e.g. bots logged in by the module).
     */
    void cleanup(String name, Runnable action);

    /**
     * Since API 1.3. Told about every line of a successful deal in a stock private store (hook P5-STORE-DEAL),
     * bots included. Guarded like every listener; removed when the module is disabled.
     */
    default void onStoreDeal(StoreDealListener listener) {
        throw new UnsupportedOperationException("onStoreDeal needs platform API 1.3");
    }

    /**
     * Since API 1.4. A real player asked a bot for a trade (hook P6-BOT-TRADE): the listener may answer for the bot.
     * Guarded like every listener; removed when the module is disabled.
     */
    default void onBotTradeRequest(BotTradeListener listener) {
        throw new UnsupportedOperationException("onBotTradeRequest needs platform API 1.4");
    }

    /**
     * Since API 1.5. A real player invited a bot to a party (hook P6-BOT-PARTY): the listener answers for the bot.
     * Guarded like every listener; removed when the module is disabled.
     */
    default void onBotPartyRequest(BotPartyListener listener) {
        throw new UnsupportedOperationException("onBotPartyRequest needs platform API 1.5");
    }

    /**
     * Since API 1.9. A real player challenged a bot to a duel (hook P7-BOT-DUEL): the listener answers for the bot.
     * Guarded like every listener; removed when the module is disabled.
     */
    default void onBotDuelRequest(BotDuelListener listener) {
        throw new UnsupportedOperationException("onBotDuelRequest needs platform API 1.9");
    }

    /**
     * Since API 1.10. Stock {@code isAutoAttackable} was false; the listener may still allow the attack (hook
     * {@code P7-ATTACKABLE}, PK bots). Guarded; removed when the module is disabled.
     */
    default void onBotAttackable(BotAttackableListener listener) {
        throw new UnsupportedOperationException("onBotAttackable needs platform API 1.10");
    }

    /**
     * Since API 1.11. A real player invited a bot into a clan / academy (hook P7-BOT-PLEDGE): the listener answers for
     * the bot. Guarded; removed when the module is disabled.
     */
    default void onBotPledgeRequest(BotPledgeListener listener) {
        throw new UnsupportedOperationException("onBotPledgeRequest needs platform API 1.11");
    }

    /**
     * Since API 1.6. The drop and spoil of dead monsters (hook P7-DROP-FLOAT): the listener may calculate them out of
     * stock rolls. Guarded like every listener; removed when the module is disabled.
     */
    default void onDrops(DropListener listener) {
        throw new UnsupportedOperationException("onDrops needs platform API 1.6");
    }

    /**
     * Since API 1.6. Quest reward items after the stock rates (hook P7-QUEST-REWARD). Guarded; removed when the module is
     * disabled.
     */
    default void onQuestReward(QuestRewardListener listener) {
        throw new UnsupportedOperationException("onQuestReward needs platform API 1.6");
    }

    /**
     * Since API 1.7. Names of destinations in gatekeeper teleport lists (hook P8-TELEPORT-NAME). Guarded; removed when the
     * module is disabled.
     */
    default void onTeleportName(TeleportNameListener listener) {
        throw new UnsupportedOperationException("onTeleportName needs platform API 1.7");
    }

    /**
     * Since API 1.13. The stock Scheme Buffer NPC just applied one buff with {@code Skill.applyEffects}
     * (hook P11-BUFFER-TIME). A player, bot or item cast does not come here. Guarded; removed when the module is disabled.
     */
    default void onSchemeBufferBuff(SchemeBufferBuffListener listener) {
        throw new UnsupportedOperationException("onSchemeBufferBuff needs platform API 1.13");
    }

    /**
     * Since API 1.14. Keep only module spawns: the stock {@code data/spawns} folder is not loaded (hook P12-SPAWNS-STOCK-OFF),
     * the {@code data/spawns} of active modules still are. Call in {@code onEnable} (spawns load after it). Removed when the
     * module is disabled (takes effect on the next spawn reload or restart).
     */
    default void disableStockSpawns() {
        throw new UnsupportedOperationException("disableStockSpawns needs platform API 1.14");
    }

    /**
     * Since API 1.21. While stock spawns are off ({@link #disableStockSpawns()}), still load these relative paths under
     * {@code data/spawns} (e.g. {@code "Giran/GiranNPCs.xml"}). Paths with {@code ..}, absolute paths and empty entries are
     * ignored. Call in {@code onEnable} after {@code disableStockSpawns}. Cleared when the module is disabled.
     */
    default void allowStockSpawnPaths(java.util.Collection<String> relativePaths) {
        throw new UnsupportedOperationException("allowStockSpawnPaths needs platform API 1.21");
    }

    /**
     * Since API 1.15. Filter of item use (hook P13-ITEM-USE): called before the stock handler of every non-equipment item a
     * player uses; false = not used, not consumed. Removed when the module is disabled.
     */
    default void onItemUse(ItemUseFilter filter) {
        throw new UnsupportedOperationException("onItemUse needs platform API 1.15");
    }

    /**
     * Since API 1.15. Item lock (hook P13-ITEM-LOCK): items for which {@code lock} returns true cannot be dropped, traded, sold or
     * deposited (private store, warehouse, freight, death drop). Removed when the module is disabled.
     */
    default void lockItems(ItemLock lock) {
        throw new UnsupportedOperationException("lockItems needs platform API 1.15");
    }

    /**
     * Since API 1.16. Damage filter (hook P14-DAMAGE-BLOCK): {@code filter} returning true cancels HP damage to a creature
     * (attacks, skills, DoT, summons). Removed when the module is disabled.
     */
    default void onDamage(DamageFilter filter) {
        throw new UnsupportedOperationException("onDamage needs platform API 1.16");
    }

    /** API 1.17: allow the player to buy from a buylist without a merchant (hook P15-BUYLIST), e.g. the standard GM shop. */
    default void allowBuyList(BuyListFilter filter) {
        throw new UnsupportedOperationException("allowBuyList needs platform API 1.17");
    }

    /**
     * Since API 1.18. An NPC may damage a door (hook P16-DOOR-NPC). Stock refuses every NPC hit on a door. The filter
     * returns true only for doors the module owns. Removed when the module is disabled.
     */
    default void allowNpcDoorAttack(DoorNpcAttack attack) {
        throw new UnsupportedOperationException("allowNpcDoorAttack needs platform API 1.18");
    }

    /**
     * Since API 1.19. A Monster-type NPC may fight a monster (hook P17-NPC-FIGHT). Stock refuses every monster-vs-monster
     * hit. The filter returns true only for NPCs the module owns. Removed when the module is disabled.
     */
    default void allowNpcFight(NpcFight fight) {
        throw new UnsupportedOperationException("allowNpcFight needs platform API 1.19");
    }

    /**
     * Since API 1.22. Level-up vitals filter (hook P18-LEVEL-VITALS): when {@code filter.keep} returns true for a player,
     * stock does not refill HP/MP/CP to max on level-up — current values stay, clamped to the new max. Removed when the
     * module is disabled.
     */
    default void onLevelUpVitals(LevelUpVitalsFilter filter) {
        throw new UnsupportedOperationException("onLevelUpVitals needs platform API 1.22");
    }
}
