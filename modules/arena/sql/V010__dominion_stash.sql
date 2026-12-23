-- Dominion isolated inventory & economy: crash-safe lobby snapshot per real player.
CREATE TABLE IF NOT EXISTS mod_arena_dominion_stash (
  char_id       INT UNSIGNED      NOT NULL PRIMARY KEY,
  level         TINYINT UNSIGNED  NOT NULL,
  class_id      SMALLINT UNSIGNED NOT NULL,
  base_class    SMALLINT UNSIGNED NOT NULL,
  exp           BIGINT UNSIGNED   NOT NULL,
  sp            INT UNSIGNED      NOT NULL,
  adena         BIGINT UNSIGNED   NOT NULL,
  death_penalty TINYINT UNSIGNED  NOT NULL DEFAULT 0,
  hennas        VARCHAR(64)       NOT NULL DEFAULT '0,0,0',
  shortcuts     TEXT              NOT NULL,
  items         MEDIUMTEXT        NOT NULL,
  saved_at      BIGINT            NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
