-- arena (stage E1): players seen on the Arena server. Ratings and matches come in later stages (V002+).
CREATE TABLE IF NOT EXISTS mod_arena_player (
  char_id        INT UNSIGNED NOT NULL PRIMARY KEY,
  char_name      VARCHAR(35)  NOT NULL,
  first_seen     BIGINT       NOT NULL,
  last_login     BIGINT       NOT NULL,
  lobby_returns  INT UNSIGNED NOT NULL DEFAULT 0
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb3 COLLATE=utf8mb3_unicode_ci;
