-- 옛 요청은 늘 영역 셋을 모두 요청했습니다(MeetingAnalysisSchema.LEGACY_REGIONS 순서). 그 값을 기본값으로 두어 표를 다시 쓰지
-- 않고 채우고, 새 행은 코드가 값을 넣으므로 기본값은 바로 지웁니다.
ALTER TABLE meeting_analysis_requests
    ADD COLUMN requested_regions TEXT NOT NULL DEFAULT 'RELATIONS,EVALUATION,SUMMARY';

ALTER TABLE meeting_analysis_requests
    ALTER COLUMN requested_regions DROP DEFAULT;
