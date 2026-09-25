-- 화자 분리 업체 결과 원문 (APP-693)
--
-- 매핑은 diarization 구간만 쓰고 나머지(warning·exclusiveDiarization·신뢰도)는 버려 왔다.
-- 업체는 결과를 24시간 뒤 지우므로 우리가 남기지 않으면 되돌아볼 원본이 없다.
--
-- raw_result_origin 은 그 원문이 어느 실행에서 왔나다. webhook·poll 은 매핑에 쓰인 바로 그 결과이고
-- shadow-rerun 은 이 열이 생기기 전 노트를 운영자가 다시 돌려 손으로 넣은 **다른 실행**이다 —
-- 코드는 shadow-rerun 을 쓰지 않는다. 섞이면 매핑과 원문이 어긋나 보여도 이유를 알 수 없다.
--
-- 새 열뿐이라 기존 값을 덮지 않는다. 노트 삭제는 기존 fk_diarization_jobs_note CASCADE 로 같이 지운다.
--
-- 되돌리기: ALTER TABLE diarization_jobs DROP CONSTRAINT ck_diarization_jobs_raw_result_origin,
--   DROP COLUMN raw_result, DROP COLUMN raw_result_origin, DROP COLUMN raw_result_at;  (쌓인 원문은 잃는다)

ALTER TABLE diarization_jobs
  ADD COLUMN raw_result        JSONB,
  ADD COLUMN raw_result_origin TEXT,
  ADD COLUMN raw_result_at     TIMESTAMP(6) WITH TIME ZONE,
  ADD CONSTRAINT ck_diarization_jobs_raw_result_origin
    CHECK (raw_result_origin IS NULL OR raw_result_origin IN ('webhook', 'poll', 'shadow-rerun'));
