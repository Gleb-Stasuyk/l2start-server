-- Defense statistics: finished runs and per-player totals (real players only, bots are never recorded).
CREATE TABLE IF NOT EXISTS mod_arena_defense_run (
  id          INT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
  leader_id   INT UNSIGNED NOT NULL,
  leader_name VARCHAR(35)  NOT NULL,
  result      VARCHAR(8)   NOT NULL,
  wave        INT UNSIGNED NOT NULL,
  duration_s  INT UNSIGNED NOT NULL,
  kills       INT UNSIGNED NOT NULL,
  players     TINYINT UNSIGNED NOT NULL,
  bots        TINYINT UNSIGNED NOT NULL,
  members     TEXT         NOT NULL,
  ended_at    BIGINT       NOT NULL,
  KEY idx_wave (wave, duration_s)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;

CREATE TABLE IF NOT EXISTS mod_arena_defense_player (
  char_id    INT UNSIGNED NOT NULL PRIMARY KEY,
  char_name  VARCHAR(35)  NOT NULL,
  runs       INT UNSIGNED NOT NULL DEFAULT 0,
  wins       INT UNSIGNED NOT NULL DEFAULT 0,
  best_wave  INT UNSIGNED NOT NULL DEFAULT 0,
  kills      INT UNSIGNED NOT NULL DEFAULT 0,
  damage     BIGINT UNSIGNED NOT NULL DEFAULT 0,
  deaths     INT UNSIGNED NOT NULL DEFAULT 0,
  updated_at BIGINT       NOT NULL DEFAULT 0,
  KEY idx_best (best_wave, wins)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
