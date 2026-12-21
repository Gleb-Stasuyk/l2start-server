Profile **arena** (second game server, compose profile `arena`), game server overrides. Same mechanism as `../../online`:

- `<File>.ini` with `Key = Value` lines: merged into stock `dist/game/config/<File>.ini` (Custom files go to `Custom/<File>.ini`).
- `platform.local.ini`, `modules.local.ini`: copied as is (docs/MODULES.md); `modules/<id>.ini`: module settings.
- Server id, hexid and game port are not here: they come from `profiles/arena.env` (`L2S_ARENA_*`) through `docker/entrypoint.sh`.

Stage E0: `Server.ini` (ServerListType = Event).

Stage E1 (module `arena`, docs/ARENA_PLAN.md):
- `Player.ini`: characters start at level 80 with all class skills (AutoLearnSkills), no tutorial, no death penalty, no delevel.
- `Rates.ini`: XP/SP 0 (also in party).
- `Custom/StartingLocation.ini`: new characters appear in the lobby (Town of Giran square, giran_town_peace2).
- `modules.local.ini`: `arena = on`, open-world modules off (bots, market, town buffer, floating rates, world info, stock NPCs, starter kit...).
- `modules/arena.ini`: arena settings (lobby point in Giran, stock spawns off with Giran town NPC allowlist).
- No `Development.ini NoSpawns`: it would also drop module spawns (the lobby NPC). Full stock world spawns are turned off by the
  arena module through hook P12-SPAWNS-STOCK-OFF, with `StockSpawnAllow = Giran/GiranNPCs.xml` (docs/PLATFORM_HOOKS.md).
