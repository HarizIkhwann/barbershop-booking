-- A booking can be moved once from its secret link. Null means it never was.
ALTER TABLE booking ADD COLUMN rescheduled_at timestamptz;
