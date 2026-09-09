-- 처리 당시 읽은 전사와 결과를 함께 보관합니다. 과거 성공의 대상을 현재 전사로 추정하지 않습니다.
-- 구버전 앱으로 되돌릴 때는 이 nullable 열을 남겨도 됩니다. 기존 데이터는 변경하지 않습니다.
ALTER TABLE diarization_jobs ADD COLUMN mapping_result JSONB;
