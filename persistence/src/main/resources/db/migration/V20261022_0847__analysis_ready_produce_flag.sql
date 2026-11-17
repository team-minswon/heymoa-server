SET LOCAL lock_timeout = '5s';

ALTER TABLE followup_operational_flags
    DROP CONSTRAINT ck_followup_operational_flags_key,
    ADD CONSTRAINT ck_followup_operational_flags_key
        CHECK (flag_key IN ('reminder_produce', 'reminder_consume', 'auto_end_execute', 'eligible_since',
                            'analysis_ready_produce'));
