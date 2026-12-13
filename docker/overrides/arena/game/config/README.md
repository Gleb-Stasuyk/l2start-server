Profile **arena** (second game server, compose profile `arena`), game server overrides. Same mechanism as `../../online`:

- `<File>.ini` with `Key = Value` lines: merged into stock `dist/game/config/<File>.ini` (Custom files go to `Custom/<File>.ini`).
- `platform.local.ini`, `modules.local.ini`: copied as is (docs/MODULES.md); `modules/<id>.ini`: module settings.
- Server id, hexid and game port are not here: they come from `profiles/arena.env` (`L2S_ARENA_*`) through `docker/entrypoint.sh`.

Stage E0: only `Server.ini`. Stage E1 adds Player.ini (start level 80), Rates.ini, Development.ini and the arena module settings.
