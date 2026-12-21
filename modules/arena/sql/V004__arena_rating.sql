-- arena (stage E5): Elo ratings (1x1 and party, per player), arena title, and one row per finished match (for the site, E7).
ALTER TABLE mod_arena_player
  ADD COLUMN IF NOT EXISTS rating_1x1   INT          NOT NULL DEFAULT 1000,
  ADD COLUMN IF NOT EXISTS rating_party INT          NOT NULL DEFAULT 1000,
  ADD COLUMN IF NOT EXISTS games_1x1    INT UNSIGNED NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS games_party  INT UNSIGNED NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS arena_title  VARCHAR(16)  NOT NULL DEFAULT '';

CREATE INDEX IF NOT EXISTS mod_arena_player_r1 ON mod_arena_player (rating_1x1);
CREATE INDEX IF NOT EXISTS mod_arena_player_rp ON mod_arena_player (rating_party);

CREATE TABLE IF NOT EXISTS mod_arena_match (
  id          BIGINT UNSIGNED NOT NULL AUTO_INCREMENT PRIMARY KEY,
  mode        VARCHAR(8)   NOT NULL,              -- 1x1 | party
  finished_at BIGINT       NOT NULL,              -- epoch ms
  duration_ms BIGINT       NOT NULL,
  team_a      VARCHAR(128) NOT NULL,              -- char_id list
  team_b      VARCHAR(128) NOT NULL,
  wins_a      TINYINT UNSIGNED NOT NULL,
  wins_b      TINYINT UNSIGNED NOT NULL,
  winner      TINYINT      NOT NULL,              -- 0 = A, 1 = B, -1 = tie
  forfeit     TINYINT(1)   NOT NULL DEFAULT 0,
  rated       TINYINT(1)   NOT NULL DEFAULT 1,
  reason      VARCHAR(64)  NULL,                  -- anti-feed reason when not rated
  rating_a    INT          NOT NULL,              -- side average before the match
  rating_b    INT          NOT NULL,
  delta_a     INT          NOT NULL DEFAULT 0,
  delta_b     INT          NOT NULL DEFAULT 0,
  KEY mod_arena_match_time (finished_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_unicode_ci;
