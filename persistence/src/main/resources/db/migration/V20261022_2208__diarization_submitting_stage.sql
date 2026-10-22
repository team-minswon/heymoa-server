-- APP-1390: 업체 제출 직전 단계 SUBMITTING 을 더한다.
-- 조립 작업자가 잡 행을 잠근 짧은 트랜잭션에서 ASSEMBLING -> SUBMITTING 으로 옮긴 뒤 업체를 부른다. 노트 삭제(CASCADE)는 그 잠금을
-- 기다리므로 「삭제가 커밋된 뒤 새 제출」이 생기지 않는다. 종료 인터럽트 판정(APP-757)도 메모리 표시 대신 이 단계를 본다.
-- 값을 덮지 않는다. 되돌리려면 SUBMITTING 행을 AWAITING_REVIEW(FAILED)로 마감한 뒤 제약을 이전 목록으로 되돌린다.
ALTER TABLE diarization_jobs DROP CONSTRAINT ck_diarization_jobs_stage;
ALTER TABLE diarization_jobs ADD CONSTRAINT ck_diarization_jobs_stage
    CHECK (stage IN ('READY', 'ASSEMBLING', 'SUBMITTING', 'SUBMITTED', 'AWAITING_REVIEW', 'CONFIRMED'));
