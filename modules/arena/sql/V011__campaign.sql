-- Seven Seals story campaign: crash-safe Arena lobby stash + persistent chapter progression per character.
CREATE TABLE IF NOT EXISTS mod_arena_campaign_stash (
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

CREATE TABLE IF NOT EXISTS mod_arena_campaign_progress (
  char_id          INT UNSIGNED      NOT NULL PRIMARY KEY,
  chapter          TINYINT UNSIGNED  NOT NULL DEFAULT 1,
  chapters_cleared TINYINT UNSIGNED  NOT NULL DEFAULT 0,
  level            TINYINT UNSIGNED  NOT NULL,
  class_id         SMALLINT UNSIGNED NOT NULL,
  base_class       SMALLINT UNSIGNED NOT NULL,
  exp              BIGINT UNSIGNED   NOT NULL,
  sp               INT UNSIGNED      NOT NULL,
  adena            BIGINT UNSIGNED   NOT NULL,
  hennas           VARCHAR(64)       NOT NULL DEFAULT '0,0,0',
  shortcuts        TEXT              NOT NULL,
  items            MEDIUMTEXT        NOT NULL,
  completions      INT UNSIGNED      NOT NULL DEFAULT 0,
  updated_at       BIGINT            NOT NULL
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4;
