-- arena (stage E4): party match counters per player. Elo / seasons come in E5.
ALTER TABLE mod_arena_player
  ADD COLUMN IF NOT EXISTS party_wins   INT UNSIGNED NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS party_losses INT UNSIGNED NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS party_draws  INT UNSIGNED NOT NULL DEFAULT 0;
