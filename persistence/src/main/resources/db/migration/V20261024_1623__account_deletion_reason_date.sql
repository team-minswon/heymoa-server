ALTER TABLE account_deletion_reasons ADD COLUMN deleted_on DATE;
UPDATE account_deletion_reasons SET deleted_on = (deleted_at AT TIME ZONE 'Asia/Seoul')::date;
ALTER TABLE account_deletion_reasons ALTER COLUMN deleted_on SET NOT NULL;
ALTER TABLE account_deletion_reasons DROP COLUMN deleted_at;
