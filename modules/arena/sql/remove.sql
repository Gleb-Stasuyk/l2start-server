-- Manual removal of the arena module tables (the platform never runs this file).
DROP TABLE IF EXISTS mod_arena_campaign_progress;
DROP TABLE IF EXISTS mod_arena_campaign_stash;
DROP TABLE IF EXISTS mod_arena_dominion_stash;
DROP TABLE IF EXISTS mod_arena_defense_player;
DROP TABLE IF EXISTS mod_arena_defense_run;
DROP TABLE IF EXISTS mod_arena_defense_stash;
DROP TABLE IF EXISTS mod_arena_waves;
DROP TABLE IF EXISTS mod_arena_player;
DELETE FROM platform_module_migrations WHERE module_id = 'arena';
