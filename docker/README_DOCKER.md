# Docker: l2start-server

Проект compose `l2s`: контейнеры `l2s-db`, `l2s-db-init` (одноразовый импорт SQL), `l2s-login`, `l2s-game`;
тома `l2s-db-data`, `l2s-login-logs`, `l2s-game-logs`; сеть `l2s-net`. С `l2-*`, `lw-*`, `site-*` не пересекается.

## Профили

| | `solo` | `online` |
|---|---|---|
| Порты слушают | `127.0.0.1` | `0.0.0.0` |
| Адрес игрового сервера для клиента (`L2S_PUBLIC_HOST`) | `127.0.0.1` | IP VPS (в `docker/.env`) |
| `AutoCreateAccounts` | True | **False** |
| Heap игрового сервера | 512m..2g | 2g..4g |
| Перезапуск | нет | `unless-stopped` |

Профиль — это `profiles/<профиль>.env` плюс файлы `overrides/<профиль>/<login|game>/config/<File>.ini` со строками
`Key = Value`. Они накладываются на стоковые ini **внутри контейнера**, `core/` не меняется.
Секреты (пароль БД для `online`, IP) лежат в `docker/.env` (не в git, пример в `.env.example`).

## Команды

```bat
start.bat solo | online [rebuild]
stop.bat
docker logs -f l2s-game
docker compose --env-file profiles\solo.env ps
```

Без bat-файлов: `docker compose --env-file profiles/solo.env up -d --build`.

## База данных

При первом запуске `l2s-db-init` импортирует `core/dist/db_installer/sql/{login,game}/*.sql`, **только если БД пустая**.
Данные сохраняются в томе `l2s-db-data`. Полный сброс: `docker compose --env-file profiles\solo.env down -v` (удаляет все аккаунты и персонажей).

### Бэкап и восстановление

Перед каждым `start.bat solo rebuild` (или `online rebuild`) `start.bat` вызывает `backup-db.bat`:
дамп `mariadb-dump | gzip` в `F:\l2start-server\backups\l2s-YYYYMMDD-HHMM.sql.gz`, хранятся **последние 10** файлов.
Если контейнера `l2s-db` ещё нет (первый запуск) — бэкап пропускается. Если дамп падает — rebuild не идёт.

Вручную:
```bat
cd F:\l2start-server\docker
backup-db.bat solo
```

Восстановить (останавливает game/login, заливает дамп в `l2s-db`):
```bat
cd F:\l2start-server\docker
restore.bat ..\backups\l2s-20261019-1145.sql.gz
start.bat solo
```

Папка `backups/` в git не попадает (`.gitignore`).

## Геодата

Геодата не хранится в git. Чтобы подключить, укажи папку с `*.l2j` в `docker/.env`:
`L2S_GEODATA_DIR=F:/l2start-data/geodata`, затем перезапусти. Без неё сервер работает, как текущие серверы.

## Память

Docker Desktop сейчас ~3,8 ГБ. Профиль `solo` держит игровой сервер в 2 ГБ heap.
Если будет мало, увеличь память WSL в `%USERPROFILE%\.wslconfig` (`[wsl2]`, `memory=5GB`) и выполни `wsl --shutdown`
(остановит все контейнеры).

## Игровые настройки профилей (фаза 2)

Оба профиля (`solo` и `online`) используют **стоковые механики и рейты Mobius (x1)**. Игровые override (КТ3, оба профиля
одинаково) — только `overrides/<profile>/game/config/Player.ini`:

- `AutoLoot = True` — дроп с обычных мобов сразу в инвентарь (игрокам и ботам); травы (`AutoLootHerbs`) и дроп рейдов/боссов
  (`AutoLootRaids`) — стоково, руками; при полном инвентаре дроп падает на землю (`AutoLootSlotLimit`, сток);
- `DisableTutorial = False` — туториал и диалоги Newbie Helper / Grand Master после создания персонажа (как в стоке).
  Побочный эффект (сток): Newbie Helper больше не выдаёт награды туториала (новичковые заряды, жетоны).

В `overrides/<profile>/login/config/Server.ini` — только сетевые/аккаунт-ключи.
Сверху включены 2 модуля: `starter-kit` и `lw-fixes` (`modules/README.md`).

На будущее: соло-настройки (рейты, автолут, вес, бесплатные профы, чемпионы и т.п.) будет выставлять лаунчер через
этот же механизм override.

## Модули (фаза 1)

- Образ содержит модули из `modules/` (`/opt/l2/game/modules`) и `game/config/{platform.ini,modules.ini}`.
- Профиль платформы = `L2S_PROFILE` (`solo` / `online`), передаётся в контейнер как `L2_PROFILE`.
- Переключатели без правки файлов: скопируй `modules.env.example` в `modules.env` (`L2_MODULE_<ID>=on|off`, `L2_MOD_<ID>__<KEY>=...`, `L2_PLATFORM__<KEY>=...`), затем `start.bat solo`.
- Файлы: `overrides/<profile>/game/config/platform.local.ini`, `modules.local.ini`, `modules/<id>.ini` (см. `docs/MODULES.md`).
- Smoke-тест: `"C:\Program Files\Git\bin\bash.exe" tools/smoke.sh --build` (из корня репо). Отдельный compose-проект `l2s-smoke`:
  контейнеры `l2s-smoke-*`, сеть `l2s-smoke-net`, тома `l2s-smoke-*` (удаляются в конце), образы `l2start-server:smoke-runtime`/`:smoke`,
  без портов хоста. Стек solo/online (`l2s-*`, `l2s-db-data`) не трогает и может работать параллельно. Перед smoke — `backup-db.bat`.

## Второй игровой сервер «Arena» (этап Э0, `docs/ARENA_PLAN.md`)

Отдельный игровой сервер рядом с Sieghardt: тот же логин-сервер и те же аккаунты (один логин и пароль с сайта на оба сервера),
но свой порт, свой server id, своя игровая БД и свои оверрайды. Включается **compose-профилем `arena`**; без него стек
(`l2s-db`, `l2s-db-init`, `l2s-login`, `l2s-game`) и его `docker compose config` не меняются.

| | Sieghardt (`l2s-game`) | Arena (`l2s-game-arena`) |
|---|---|---|
| server id | 2 (стоковый `core/dist/game/config/hexid.txt`) | 3 (`L2S_ARENA_SERVER_ID`, entrypoint пишет `hexid.txt`) |
| порт клиента | 7777 | 7778 (`L2S_ARENA_PORT`, entrypoint пишет `GameserverPort`) |
| БД | `l2start` (+ аккаунты логина) | `l2arena` в том же MariaDB (создаёт `l2s-db-init-arena`); аккаунты остаются в `l2start` |
| RAM | `mem_limit` 4–5g, heap 2–3.5g | `mem_limit` 1536m, heap 256m..896m (`L2S_ARENA_MEM/XMS/XMX`; Э1: без мировых спавнов) |
| оверрайды | `overrides/<solo\|online>/` | `overrides/arena/` (`Server.ini`: `ServerListType = Event`, `AcceptAlternateID = False`) |
| платформа | `L2_PROFILE` = профиль стека | всегда `online` (`L2S_ARENA_PLATFORM_PROFILE`) |
| логи | том `l2s-game-logs` | том `l2s-game-arena-logs` |

Запуск (Windows, из папки `docker`):

```bat
start.bat solo arena rebuild   rem первый раз или после обновления кода: backup БД, сборка образа, login + Sieghardt + Arena
start.bat solo arena           rem без пересборки (то же: start.bat arena)
stop.bat arena                 rem остановить только Arena (Sieghardt и логин работают)
stop.bat                       rem остановить всё, включая Arena
```

Без bat-файлов:

```bat
docker compose --env-file profiles\solo.env --env-file profiles\arena.env --profile arena up -d --build
docker compose --env-file profiles\solo.env --profile arena stop
```

Порядок `--env-file`: базовый профиль, `arena.env`, потом `docker/.env` (он перекрывает всё). Для `online`-стека на VPS
`L2S_ARENA_HEXID`, `L2S_ARENA_PORT` и т.д. можно переопределить в `docker/.env`.

Как проверить, что Arena зарегистрировалась как сервер 3:

- `docker logs l2s-login`: `Updated Gameserver [3] ... IP's:` (и `Updated Gameserver [2] ...` для Sieghardt);
- `docker logs l2s-game-arena`: `[entrypoint/game] server identity: ServerID=3`, `GameserverPort = 7778`, затем
  `LoginServerThread: Registered on login as Server 3: ...`;
- `docker logs l2s-game`: `Registered on login as Server 2: Sieghardt`;
- `docker exec l2s-db mariadb -uroot -p... l2start -e "select server_id, host from gameservers"`: строки 2 и 3.

Заметки:

- Имя в списке серверов клиент берёт из своего файла по id, поэтому сервер 3 в клиенте называется по-стоковому («Kain»)
  с меткой Event; в логе логина имя тоже стоковое из `login/data/servername.xml`.
- Hexid арены лежит в `profiles/arena.env` (как стоковый hexid Sieghardt лежит в git): порт регистрации 9014 доступен только
  внутри docker-сети. Ключ проверяется логином при каждом старте (таблица `gameservers`); `AcceptAlternateID = False`
  делает несовпадение ошибкой вместо тихой регистрации под другим id. Сменить ключ: поправить `L2S_ARENA_HEXID` в `docker/.env`
  и удалить строку 3 из `gameservers`.
- Памяти Docker Desktop (`.wslconfig`, `memory=`) нужно хватать на оба сервера: solo Sieghardt (до 5g) + Arena (2g) + БД + логин; безопаснее `memory=8GB`.
- Бэкап (`backup-db.bat`, `start.bat ... rebuild`) пока копирует только БД `l2start`; `l2arena` в Э0 пустая и в бэкап не входит.
- Геодата арены: нужна только область Колизея Адена `24_19.l2j`; `L2S_ARENA_GEODATA_DIR` в `docker/.env` (по умолчанию пусто).
