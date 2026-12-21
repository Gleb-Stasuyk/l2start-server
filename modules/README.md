# modules/

Модули сервера: одна папка `modules/<id>/` на модуль (см. `docs/MODULES.md`, минимальный пример там же).
Поставляемые модули:

| Модуль | Что | Хуки |
|---|---|---|
| `starter-kit` | стартовая экипировка 9 стартовых классов (NG-топ + 1000 зарядов), как на сборке E: | `P2-DATA-INITEQUIP` |
| `lw-fixes` | исправления из Living Worlds без хуков: обновление клиента после выпадения проклятого оружия | нет |
| `bots-core` | ядро ботов (фаза 3): персонажи без клиента, создание «как у игрока», вход/выход, `//bots`; **только `solo`** | `P3-BOT-CHARINFO`, `P3-BOT-WHISPER` |
| `rates-floating` | рейты x10: плавающий дроп и спойл (шанс 3×F доп. стоковыми роллами, адена ровно x5, стакающиеся x1..x3, «ровно 1» для экипировки и т. п.), ценные квестовые награды x1 (`docs/RATES_PLAN.md`); дроп чемпионов и shift+клик дроп/спойл с нашими шансами (`docs/EXTRAS_PLAN.md`) | `P7-DROP-FLOAT`, `P7-QUEST-REWARD` |
| `world-info` | уровни монстров в списках телепортов («Cruma Tower (40-47)») | `P8-TELEPORT-NAME` |
| `town-buffer` | платные бафферы-БОТЫ (пророки bots-core) у ГК Глудио/Диона/Гирана/Адена/Годдарда: трейд адены 20k…200k → полный баф мага/воина, как на x100; работает там, где есть bots-core (solo) | `P6-BOT-TRADE` |
| `stock-npcs` | стоковый Scheme Buffer (NPC 50008) у ГК пяти городов и стоковый GM Shop (NPC 50010) у площади Гирана; баф этого NPC 3600 с | `P11-BUFFER-TIME` |
| `arena` | сервер Арены (docs/ARENA_PLAN.md): закрытый мир вокруг Гирана, полный сток спавнов выключен (allowlist `Giran/GiranNPCs.xml`), лобби на площади с Arena Manager (95100), возврат в лобби при входе, телепорте и выходе из зон; Э2: выбор 3-й профессии, сеты S+4, бафы, бесконечные заряды, запреты (предметы не передаются, зелья и призыв вне лобби). Выключен по умолчанию, включается только в `docker/overrides/arena` | `P12-SPAWNS-STOCK-OFF`, `P13-ITEM-USE`, `P13-ITEM-LOCK` |
| `bots-olympiad` | олимпиада ботов, фаза 9 A–E: ростер 40 дворян у NPC 31688, добор редкого classed, смесь A/S, SS+SPS, бой по роли | `P9-OLY-WAIT` |

`starter-kit`, `lw-fixes`, `rates-floating`, `world-info`, `town-buffer` и `stock-npcs` включены в `solo` и `online`, `bots-core` — только в `solo`; `arena` — только на сервере Арены (`modules.local.ini` профиля arena).
`bots-olympiad` включён в `solo` и `online`; без bots-core (online) он грузится и ничего не делает.

Всё остальное в обоих профилях — стоковые механики и рейты Mobius (x1). Выключить модуль: `L2_MODULE_<ID>=off`
(или `modules.ini`); выключить все: `L2_PLATFORM__DISABLEALL=true`.
Тестовые модули для проверки платформы лежат отдельно в `platform/test/fixtures/modules/` и попадают
только в smoke-образ (`docker build --target smoke`), никогда в настоящий сервер.
