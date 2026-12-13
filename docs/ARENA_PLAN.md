# Арена: PvP-арена 1x1 и пати на пати (план)

Статус: этап Э0 сделан, остальное по согласованию с Глебом (агент реализует этап за этапом, перед каждым пишет детали и ждёт «ок»).
Правила: `core/` только хуками, фичи модулем `modules/arena`, коммит на шаг, PR драфтами, в `main` только по команде Глеба (AGENTS.md).

## Решения (согласовано с Глебом)

- Вариант A: отдельный игровой сервер «Arena» (server id 3) на том же логин-сервере и аккаунтах, своя БД `l2arena` в том же MariaDB, порт 7778,
  `mem_limit` 2g. Вариант B (режим внутри Sieghardt) отклонён: нельзя закрыть мир и выдавать персонажей сразу 80 уровня, ломается продакшен.
- Классы: все 3-и профессии. Без саммонов и питомцев в 1x1.
- Экипировка: S-грейд +4 с бижутерией, 2-3 сета на класс; заряды без лимита; зелий HP/MP/CP в боях нет; баффы только в лобби.
- Пати: по умолчанию 3x3 (настраивается). Матч: bo3, раунд 3 минуты, ничья по проценту HP.
- Награды: только титул. Карта: Колизей Адена (инстанс `3049`, зоны `colosseum_*`, геодата только `24_19.l2j`). Аккаунты общие с сайтом.
- Список серверов: `ServerListType = Event` (имя клиент берёт из своего файла по id, стоковое для id 3).

## Этапы

| Этап | Что | Где | Проверка | Оценка |
|---|---|---|---|---|
| Э0 | Каркас второго сервера: compose-профиль `arena`, hexid/порт из env, `overrides/arena/`, БД `l2arena` | `docker/*` | `docker compose config` с профилем и без; в логе логина сервер 3 | 1-1,5 дня |
| Э1 | Модуль `arena` (скелет, конфиг `ArenaMode`, миграции `mod_arena_*`), закрытый мир (хук отключения стоковых спавнов, лобби в мирной зоне Колизея, возврат в лобби), `StartingLevel=80`, XP/штрафы смерти выключены | `modules/arena`, `docker/overrides/arena/`, `SpawnData` (хук `P12-*`), `docs/PLATFORM_HOOKS.md` | `ant test`, `tools/check-hooks.sh`, вход в игру: 80 уровень, лобби | 3 дня |
| Э2 | NPC-распорядитель: выбор 3-й профессии, мультиселлы сетов S+4 и расходников, баффер в лобби | `modules/arena/data/*` (id из блока 95100+, `docs/ID_RANGES.md`) | вход, смена класса, одинаковые сеты | 2-2,5 дня |
| Э3 | Движок матча 1x1: очередь `.1x1`/`.leave`/NPC, динамический инстанс, раунды, таймер, bo3, возврат в лобби, выход из игры = поражение | `modules/arena/src/*` | JUnit на автомат и очередь, ручной бой | 5-6 дней |
| Э4 | Пати на пати `.party` (3x3 по умолчанию) | `modules/arena/src/*` | JUnit, ручной тест 3x3 | 3-3,5 дня |
| Э5 | Рейтинг (Elo), антифид, титул-награда, `.rank`/`.top`, сезон | `modules/arena/sql`, `src` | JUnit, прогон 10 матчей | 3 дня |
| Э6 | Боты-наполнители (опционально): `ArenaPool` в bots-core, стойка в bots-brain-basic | `modules/bots-core`, `bots-brain-basic` | JUnit, прогон без клиентов | 4-6 дней |
| Э7 | Таблица рейтинга на сайте (репо `l2start_site`) | отдельный PR | сайт | 2-3 дня |
| Э8 | Смоук и выкатка на ВМ (по команде «выкатывай», с бэкапом БД) | `tools/smoke.sh` | smoke, ВМ | 2 дня |

## Э0. Сделано

- `docker/docker-compose.yml`: сервисы `db-init-arena` и `game-arena` в compose-профиле `arena` (порт 7778, `mem_limit` 2g, heap 256m..1280m,
  оверрайды `overrides/arena/`, том логов `l2s-game-arena-logs`). Без профиля `arena` вывод `docker compose config` для solo и online не изменился.
- `docker/entrypoint.sh`: `apply_server_identity`: `L2S_SERVER_ID` + `L2S_HEXID` переписывают `config/hexid.txt`, `L2S_GAME_PORT` ставит `GameserverPort`
  (с проверкой значений). Без переменных ничего не меняется, Sieghardt остаётся id 2 по стоковому `hexid.txt`.
- `docker/profiles/arena.env`, `docker/overrides/arena/game/config/Server.ini` (`ServerListType = Event`, `AcceptAlternateID = False`).
- `start.bat` / `stop.bat`: аргумент `arena` (`start.bat solo arena [rebuild]`, `stop.bat arena`), `docker/README_DOCKER.md`, `docker/.env.example`.

Отличия от плана и решения:
- БД арены: `db-init-arena` импортирует и login-, и game-таблицы (как стоковый db-init): модули ботов и рынка читают таблицу `accounts` из БД игры.
- Платформенный профиль арены всегда `online` (FailurePolicy `abort`, модули по умолчанию как у Sieghardt на VPS без ботов). Отключение
  ненужных арене модулей (рейты, мир, баффер и др.) в Э1.
- `AcceptAlternateID = False`: при неверном hexid сервер не стартует вместо тихой регистрации под другим id.
- Бэкап (`backup-db.bat`) пока только БД `l2start`: в Э0 `l2arena` пустая.
- Heap 1280m при `mem_limit` 2g не проверялся на реальном запуске: пока спавны мира не отключены (Э1), возможен OOM kill; тогда
  `L2S_ARENA_MEM=3g` и `L2S_ARENA_XMX=2g` в `docker/.env`.
- Проверено у Глеба (Windows, Docker Desktop): «Registered on login as Server 3: Kain», контейнер 1.536 из 2 GiB.

## Э1. Сделано

- Хук `P12-SPAWNS-STOCK-OFF` (`SpawnData.load()`, только добавленные строки-guard), API платформы **1.14.0**: `ctx.disableStockSpawns()`.
  Без модуля, который его вызвал, стоковые спавны грузятся как раньше (Sieghardt не меняется).
- Модуль `modules/arena` (`defaultEnabled` выключен везде): лобби в `colosseum_peace1` с Arena Manager (NPC 95100, заглушка),
  возврат в лобби при входе, после любого телепорта (в т.ч. `/unstuck` и «в деревню») и проверкой раз в 5 с; `//arena`;
  таблица `mod_arena_player` (V001); id 95100–95199 в `docs/ID_RANGES.md`; `MODULE.md`; тесты.
- Профиль `docker/overrides/arena/game/config`: `Player.ini` (StartingLevel 80, AutoLearnSkills, без туториала, DeathPenaltyChance 0,
  Delevel False), `Rates.ini` (XP/SP 0, и в группе), `Custom/StartingLocation.ini` (появление в лобби), `modules.local.ini`
  (`arena = on`; выключены bots-*, economy-market, town-buffer, rates-floating, world-info, stock-npcs, starter-kit, ch-buff-duration,
  return-skill), `modules/arena.ini`.
- Память: `L2S_ARENA_MEM=1536m`, `L2S_ARENA_XMX=896m` (был 2g/1280m). Если OOM — вернуть 2g/1280m в `docker/.env`.
- Ошибка `stock-npcs.xml Line=2: cvc-elt.1.a` (была и на Sieghardt, безвредная: файл всё равно грузился): `xsi:noNamespaceSchemaLocation`
  в данных двух модулей указывал на путь, которого нет в развёрнутом сервере. У `stock-npcs.xml` и `return-skill` (`2099-return.xml`) путь вёл в `core/dist/game/...`; теперь они, как остальные, ссылаются на
  `../../../../data/xsd/*.xsd` (`/opt/l2/game/data/xsd`); тест `ArenaDataTest` проверяет это для всех модулей.

Отличия от плана:
- `Development.ini NoSpawns` не используется: он выключил бы и спавны модулей (лобби). Вместо него хук P12.
- Рейд-боссы, скрипты и менеджеры (замки, Олимпиада, Seven Signs) спавнят своё отдельно, хук их не трогает; игроки до них не дойдут
  (возврат в лобби). Если понадобится — отдельный хук позже.

## Э2. Сделано

- API платформы **1.15.0**: `ctx.onItemUse` (хук `P13-ITEM-USE` в `UseItem`), `ctx.lockItems` (хук `P13-ITEM-LOCK` в
  `Item.isDropable/isTradeable/isSellable/isDepositable`), `events().vetoPlayers` (отмена действий через стоковый `TerminateReturn`,
  без хука). Без модулей, которые их используют, всё стоково (Sieghardt не меняется).
- Arena Manager (95100) вместо заглушки: выбор 3-й профессии (раса персонажа), 3 сета S+4 на класс с бижутерией, бафы
  (воин / кинжальщик-лучник / маг), восстановление сил; всё только в лобби. Заряды S без лимита (автопополнение и автоиспользование).
- Запреты: предметы арены не выбрасываются, не передаются, не продаются, не кладутся в склад; зелья только в лобби; слуги и
  питомцы вне лобби запрещены (`BlockSummons`, для Э4).
- Отличия от плана: вместо мультиселлов — выдача сетов кнопкой (бесплатно, одинаково для всех, без валюты). Смена профессии —
  в пределах расы персонажа (иначе ломается внешность); все 31 профессия доступны через персонажей разных рас.
  Новых таблиц не понадобилось.
