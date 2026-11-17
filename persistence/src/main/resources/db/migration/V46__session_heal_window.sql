ALTER TABLE sessions
  ADD COLUMN previous_token_heal_until TIMESTAMP(6) WITH TIME ZONE;
