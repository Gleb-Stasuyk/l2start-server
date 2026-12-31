# API платформы для модулей (версия 1.22.0)

Пакет `org.l2start.platform.api`. Модуль kind `jar` реализует `GameModule`; всё остальное приходит через `ModuleContext`.
Правило: **регистрируй всё только через контекст** — тогда платформа знает, что принадлежит модулю, и снимает это
при ошибке, `//module disable`, срабатывании circuit breaker и выключении сервера. Каждый вызов кода модуля
(слушатель, команда, задача) обёрнут: исключение логируется, считается и не долетает до ядра.

```java
public interface GameModule {
    void onEnable(ModuleContext ctx) throws Exception;          // регистрации (до спавнов)
    default void onServerReady(ModuleContext ctx) throws Exception {}  // мир загружен, задачи можно запускать
    default void onConfigReload(ModuleContext ctx) throws Exception {} // после //module reload
    default void onShutdown(ModuleContext ctx) throws Exception {}     // сохранить состояние (ShutdownTimeout)
}
```

| `ctx.` | Что даёт |
|---|---|
| `self()` | `id()`, `name()`, `version()`, `profile()` (solo/online), `root()` (папка модуля) |
| `log()` | `info/warn/error/debug`; в логе с префиксом `Module[<id>]:` |
| `config()` | `getString/getBoolean/getInt/getLong/getDouble/getDuration/getList/getEnum`, `source(key)`, `asMap()`; ключи только из `module.json` |
| `events()` | `onGlobal/onPlayers/onNpcs/onMonsters(EventType, Consumer)`, `onNpc(npcId, ...)`, `on(container, ...)` — слушатели событий Mobius |
| `handlers()` | `admin(IAdminCommandHandler)`, `voiced(IVoicedCommandHandler)`, `bypass(IBypassHandler)`; занятая команда → ошибка `onEnable`; с 1.7: `wrapBypass(команда, старый -> новый)` — обернуть уже зарегистрированный (стоковый) bypass, ошибки обёртки → старый обработчик, при выгрузке модуля старый возвращается |
| `scheduler()` | `schedule(name, delay, task)`, `fixedRate(name, initialDelay, period, task)` (ThreadPool Mobius) |
| `db()` | `connection()`, `update(sql, params...)`, `query/queryOne(sql, RowMapper, params...)`, `table("x")` → `mod_<id>_x` |
| `resources()` | `path("data/...")`, `html("95000.htm")` → путь для `NpcHtmlMessage.setFile` (`data/html/modules/<id>/95000.htm`) |
| `i18n()` | `get(player, key, args...)`, `get(lang, key, args...)`, `lang(player)`; файлы `i18n/messages_<lang>.properties`, формат `MessageFormat` |
| `services()` | `provide(Type.class, impl)`, `find/require(Type.class)`; видны только модулям, которые объявили зависимость |
| `botPresence(BotPresence)` | сообщить ядру, какие `Player` — боты (`player -> boolean`): хуки `P3-BOT-CHARINFO`/`P3-BOT-WHISPER` ведут себя с ботом как с игроком. Только один модуль; снимается при выключении |
| `cleanup(name, Runnable)` | действие при выключении модуля (disable, circuit breaker, остановка сервера), в обратном порядке регистраций — например вывести ботов из мира |
| `onStoreDeal(StoreDealListener)` | с 1.3: каждая строка удачной сделки в стоковой частной лавке (`StoreDeal`: продавец, покупатель, предмет, количество, цена за штуку, лавка-скупка ли; хук `P5-STORE-DEAL`), боты тоже. Только сообщает, сделку не меняет; снимается при выключении |
| `onBotTradeRequest(BotTradeListener)` | с 1.4: настоящий игрок запросил трейд у бота (хук `P6-BOT-TRADE`, стоковый запрос уже отправлен); слушатель может ответить за бота (`true` = ответил: принял через `bot.startTrade(requester)` или отказал). Только когда партнёр — бот; снимается при выключении |
| `onBotPartyRequest(BotPartyListener)` | с 1.5: настоящий игрок пригласил бота в пати (хук `P6-BOT-PARTY`, стоковое приглашение висит 15 с, у бота `activeRequester` = игрок); слушатель берёт ответ на себя (`true`) и отвечает позже со своего потока, как стоковый `RequestAnswerJoinParty`. С 1.8: `onPartyBusy` — бот уже в пати (пара ботов): модуль может ответить социально вместо стокового «член другой пати». Только когда цель — бот; снимается при выключении |
| `onBotDuelRequest(BotDuelListener)` | с 1.9: настоящий игрок вызвал бота на дуэль (хук `P7-BOT-DUEL`, стоковый `ExDuelAskStart` уже ушёл); слушатель отвечает позже, как стоковый `RequestDuelAnswerStart`. Только когда цель — бот; снимается при выключении |
| `onBotAttackable(BotAttackableListener)` | с 1.10: стоковый `Player.isAutoAttackable` вернул false; слушатель может всё же разрешить атаку (хук `P7-ATTACKABLE`, ПК-боты на белых вне взаимного PvP). Без слушателей = сток; снимается при выключении |
| `onBotPledgeRequest(BotPledgeListener)` | с 1.11: настоящий игрок пригласил бота в клан / academy (хук `P7-BOT-PLEDGE`, стоковый `AskJoinPledge` уже ушёл); слушатель отвечает позже стоковой последовательностью ответа. Только когда цель — бот; снимается при выключении |
| `onDrops(DropListener)` | с 1.6: дроп и спойл мёртвого монстра (хук `P7-DROP-FLOAT`): слушатель может собрать их из стоковых роллов (`stockRoll`), `null` = сток |
| `onQuestReward(QuestRewardListener)` | с 1.6: количество предмета-награды квеста после стоковых рейтов (хук `P7-QUEST-REWARD`) |
| `onSchemeBufferBuff(SchemeBufferBuffListener)` | с 1.13: стоковый Scheme Buffer только что наложил один баф через `applyEffects` (хук `P11-BUFFER-TIME`). Каст игрока, бота или предмета сюда не приходит. Без слушателей длительность стоковая |
| `disableStockSpawns()` | с 1.14: не грузить стоковую папку `data/spawns` (хук `P12-SPAWNS-STOCK-OFF`), спавны `data/spawns` модулей грузятся как обычно. Вызывать в `onEnable`; снимается при выключении модуля (действует со следующей загрузки спавнов). Модуль `arena` |
| `allowStockSpawnPaths(Collection)` | с 1.21: при выключенных стоковых спавнах всё же грузить перечисленные относительные пути под `data/spawns` (хук `P12-SPAWNS-STOCK-OFF`, `CoreHooks.stockSpawnAllow()`). Вызывать в `onEnable` после `disableStockSpawns`. Модуль `arena` (городские NPC Гирана) |
| `onItemUse(ItemUseFilter)` | с 1.15: фильтр использования не-экипировки (хук `P13-ITEM-USE`): `false` — предмет не используется и не тратится. Модуль `arena` (банки вне лобби, ошейники питомцев) |
| `lockItems(ItemLock)` | с 1.15: предметы, для которых `locked` вернул true, нельзя выбросить (и при смерти), передать, продать, положить в склад (хук `P13-ITEM-LOCK`). Модуль `arena` |
| `onDamage(DamageFilter)` | с 1.16: фильтр урона по HP (хук `P14-DAMAGE-BLOCK`): `true` — урона нет (атаки, скиллы, DoT, слуги). Модуль `arena` (огонь по своим, в т.ч. слуги) |
| `events().vetoPlayers(EventType, Predicate)` | с 1.15: отмена действия игрока для событий с `TerminateReturn` (например `ON_CREATURE_SKILL_USE`), без хука в ядре. Модуль `arena` (призыв в боевых зонах) |
| `allowNpcDoorAttack(DoorNpcAttack)` | с 1.18: NPC может бить дверь (хук `P16-DOOR-NPC`). Сток запрещает удар NPC по двери. Фильтр возвращает true только для своих дверей. Без фильтра = сток |
| `onLevelUpVitals(LevelUpVitalsFilter)` | с 1.22: при повышении уровня не восстанавливать HP/MP/CP полностью (хук `P18-LEVEL-VITALS`): `keep` = true оставляет текущие значения, clamped к новому max. Модуль `arena` (Оборона). Без фильтра = сток |
| `metrics()` | `counter(name).inc()/add()/get()`, `snapshot()`; видны в `//module info` |

Классы модуля грузит отдельный class loader: сначала ядро и платформа, потом свой jar, потом jar'ы объявленных зависимостей.
Другие модули невидимы.

История: **1.22.0** (арена, Оборона) — `onLevelUpVitals` (хук `P18-LEVEL-VITALS`: не полный рестор HP/MP/CP при лвлапе); **1.21.0** (арена, лобби в Гиране) — `allowStockSpawnPaths` (хук `P12-SPAWNS-STOCK-OFF`: allowlist относительных путей под `data/spawns` при выключенном полном стоке); **1.20.0** (оборона) — `BuyListFilter.list` / `bought` (хук `P15-BUYLIST`: модуль сам задаёт цены списка, например платная копия GM-шопа, и получает выданные предметы); **1.19.0** (оборона) — `allowNpcFight` (хук `P17-NPC-FIGHT`); **1.18.0** (оборона) — `allowNpcDoorAttack` (хук `P16-DOOR-NPC`); **1.17.0** (арена, fixes2) — `allowBuyList` (хук `P15-BUYLIST`); **1.16.0** (арена, Э4) — `onDamage` (хук `P14-DAMAGE-BLOCK`); **1.15.0** (арена, Э2) — `onItemUse`, `lockItems` (хуки `P13-ITEM-USE`, `P13-ITEM-LOCK`), `events().vetoPlayers`; **1.14.0** (арена, Э1) — `disableStockSpawns` (хук `P12-SPAWNS-STOCK-OFF`, модуль `arena`); **1.13.0** — `onSchemeBufferBuff` (хук `P11-BUFFER-TIME`, модуль `stock-npcs`); **1.12.0** (стартовые зоны) — тип данных модуля `skills` (хук `P9-DATA-SKILLS`); **1.11.0** (фаза 7e) — `onBotPledgeRequest` (хук `P7-BOT-PLEDGE`); **1.10.0** (фаза 7c) — `onBotAttackable` (хук `P7-ATTACKABLE`); **1.9.0** (фаза 7b) — `onBotDuelRequest` (хук `P7-BOT-DUEL`); **1.8.0** (фаза 6d) — `BotPartyListener.onPartyBusy` (хук `P6-BOT-PARTY` busy); **1.7.0** (extras) — `handlers().wrapBypass`; **1.6.0** (рейты) — `onDrops`, `onQuestReward`; **1.5.0** (фаза 6) — `onBotPartyRequest`; **1.4.0** (фаза 5) — `onBotTradeRequest`; **1.3.0** (фаза 5) — `onStoreDeal`; модули с `^1.0`–`^1.15` работают как раньше.
**1.2.0** (фаза 3) — `botPresence` и `cleanup` (модуль `bots-core`, хуки `P3-BOT-CHARINFO`, `P3-BOT-WHISPER`);
модули с `^1.0`/`^1.1` работают как раньше.
**1.1.0** (фаза 2) — новый тип данных `initialEquipment` в `module.json` (стартовая экипировка, хук `P2-DATA-INITEQUIP`);
Java-API не менялся, модули с `^1.0` работают как раньше.

Совместимость: модуль указывает `"platform": "^1.0"`. Изменения API, ломающие модули, поднимают major-версию платформы.
