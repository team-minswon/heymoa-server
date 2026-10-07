-- 전사 공백 (PRO-51 D-15): 소리는 S3 에 있는데 업체가 듣지 못한 구간. 좌표는 회의 축 ms 다.
--
-- 소리 공백(AudioGaps)은 표 없이 오브젝트에서 유도한다. 글자가 빈 자리는 침묵과 구분되지 않아 유도할 수 없으므로
-- 이 표만 예외로 남긴다.
--
--   epoch  남긴 부착의 에포크. 같은 세션·부착·종류에서 이어진 구간은 한 행을 늘린다
--   kind   TRIM(업체 재연결 따라잡기에서 버림) · NOT_SENT(밀려 온 조각이라 S3 로만 감) · UNANSWERED(버린 스트림이 답 안 함)
--
-- 노트 삭제는 notes → transcription_sessions 를 CASCADE 로 타고 내려온다. 여기도 CASCADE 가 없으면 공백이 남은 회의를
-- 못 지운다(V28 이 audio_objects 로 같은 일을 겪었다).
--
-- 되돌리기: DROP TABLE transcript_gaps. 공백 기록만 사라지고 다른 표는 이 표를 참조하지 않는다.

CREATE TABLE transcript_gaps
(
  id                       VARCHAR(13)                 NOT NULL,
  transcription_session_id VARCHAR(13)                 NOT NULL,
  epoch                    INT                         NOT NULL,
  kind                     VARCHAR(16)                 NOT NULL,
  started_at_ms            BIGINT                      NOT NULL,
  ended_at_ms              BIGINT                      NOT NULL,
  created_at               TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at               TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_transcript_gaps PRIMARY KEY (id),
  CONSTRAINT fk_transcript_gaps_session
    FOREIGN KEY (transcription_session_id) REFERENCES transcription_sessions (id) ON DELETE CASCADE,
  CONSTRAINT ck_transcript_gaps_kind CHECK (kind IN ('TRIM', 'NOT_SENT', 'UNANSWERED')),
  CONSTRAINT ck_transcript_gaps_span CHECK (started_at_ms >= 0 AND ended_at_ms > started_at_ms)
);

CREATE INDEX idx_transcript_gaps_session ON transcript_gaps (transcription_session_id);
