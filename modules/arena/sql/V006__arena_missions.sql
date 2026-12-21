-- arena missions: "Волны" (best cleared wave per character) and "Каждый сам за себя" (FFA counters, never Elo).
CREATE TABLE IF NOT EXISTS mod_arena_waves (
  char_id   INT UNSIGNED NOT NULL,
  char_name VARCHAR(35)  NOT NULL DEFAULT '',
  best_wave INT UNSIGNED NOT NULL DEFAULT 0,
  best_at   BIGINT       NOT NULL DEFAULT 0,
  runs      INT UNSIGNED NOT NULL DEFAULT 0,
  PRIMARY KEY (char_id),
  KEY idx_best (best_wave, best_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

ALTER TABLE mod_arena_player
  ADD COLUMN IF NOT EXISTS ffa_games  INT UNSIGNED NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS ffa_wins   INT UNSIGNED NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS ffa_kills  INT UNSIGNED NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS ffa_deaths INT UNSIGNED NOT NULL DEFAULT 0;
