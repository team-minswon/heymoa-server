ALTER TABLE meeting_analysis_requests
    ADD COLUMN requested_regions TEXT NOT NULL DEFAULT 'RELATIONS,EVALUATION,SUMMARY';

ALTER TABLE meeting_analysis_requests
    ALTER COLUMN requested_regions DROP DEFAULT;
