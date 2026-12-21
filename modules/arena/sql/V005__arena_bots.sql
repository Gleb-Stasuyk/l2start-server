-- arena (stage E6): matches against bots. Separate counters for the live players (never rating, games or top lists),
-- and a mark on the match row (rated = 0, reason = 'bot', bot side rating 0).
ALTER TABLE mod_arena_player
  ADD COLUMN IF NOT EXISTS bot_wins   INT UNSIGNED NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS bot_losses INT UNSIGNED NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS bot_draws  INT UNSIGNED NOT NULL DEFAULT 0;

ALTER TABLE mod_arena_match
  ADD COLUMN IF NOT EXISTS bot TINYINT(1) NOT NULL DEFAULT 0;
