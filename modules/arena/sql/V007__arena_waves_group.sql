-- arena fixes2: group waves record, separate from the solo record (bots never get records).
ALTER TABLE mod_arena_waves
  ADD COLUMN IF NOT EXISTS group_best_wave INT UNSIGNED NOT NULL DEFAULT 0,
  ADD COLUMN IF NOT EXISTS group_best_at   BIGINT       NOT NULL DEFAULT 0;
