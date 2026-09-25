-- 화자 분리 업체 결과 원문 (APP-693)
--
-- 매핑은 diarization 구간만 쓰고 나머지(warning·exclusiveDiarization·신뢰도)는 버려 왔다.
-- 업체는 결과를 24시간 뒤 지우므로 우리가 남기지 않으면 되돌아볼 원본이 없다.
-- 새 열 하나라 기존 값을 덮지 않는다. 노트 삭제는 기존 fk_diarization_jobs_note CASCADE 로 같이 지운다.
--
-- 되돌리기: ALTER TABLE diarization_jobs DROP COLUMN raw_result;  (쌓인 원문은 잃는다)

ALTER TABLE diarization_jobs ADD COLUMN raw_result JSONB;
