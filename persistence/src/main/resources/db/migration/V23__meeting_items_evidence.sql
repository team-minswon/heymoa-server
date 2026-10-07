-- 분석 결과를 TEXT 3칼럼에서 항목(meeting_items) + 근거(meeting_item_evidence) 두 테이블로 옮긴다 (APP-394).
--
-- 왜: 제품 한 줄이 "결정·변경·Action Item을 근거와 함께 축적"인데, markdown 덩어리 3개는 항목 단위로
-- 쪼갤 수도, 어느 발화에서 나왔는지 되짚을 수도 없었다. 항목이 행이 되어야 근거를 매달 수 있다.
--
-- ⚠️ 되돌릴 수 없다. create와 drop을 한 파일에 넣는 것은 **운영 데이터가 없다는 전제 위에서만**
-- 성립한다(APP-391 설계 §배포). 지금 운영 사용자가 없어서 호환 창을 만들지 않기로 했다.
--
-- 되돌리려면 무엇이 필요한가:
--   1. ALTER TABLE analysis_jobs ADD COLUMN overview TEXT, ADD COLUMN action_items TEXT, ADD COLUMN insights TEXT;
--   2. DROP TABLE meeting_item_evidence; DROP TABLE meeting_items;
-- 스키마는 이렇게 돌아오지만 **값은 돌아오지 않는다.** 세 칼럼의 markdown은 이 마이그레이션에서
-- 버려지고 어디에도 남기지 않는다 -- 항목 목록에서 markdown은 렌더링해 만들 수 있으나(APP-397이
-- 그렇게 한다) 그 역은 불가능하다. 옮길 값이 없으므로 백필도 없다.
--
-- 서버에는 롤백 경로가 없다는 점도 같이 기억한다 -- deploy.sh에 이전 이미지 캡처가 없고
-- ddl-auto: validate라 V23 적용 후 옛 JAR을 올리면 컨테이너가 아예 안 뜬다. 앞으로만 고칠 수 있다.

ALTER TABLE analysis_jobs
  DROP COLUMN overview,
  DROP COLUMN action_items,
  DROP COLUMN insights;

-- analysis_id에 매단다(note_id가 아니라). 재분석하면 새 잡 아래 새 항목이 생기고 옛 잡의 항목은
-- 남는다 -- latest가 가리키는 곳만 바뀐다. note_id를 함께 두는 것은 프로젝트 횡단 조회와 콜백의
-- 세그먼트 소속 검증이 "노트별 최신 잡" lateral join 없이 끝나게 하기 위해서다.
--
-- status·origin은 스키마 선반영이다(S-007). 칼럼과 기본값만 두고 애플리케이션 로직은 만들지 않는다 --
-- 항목 확정·편집(F8-2)이 바로 뒤 칸이고 M2 확정률 지표가 status 없이는 측정 불가다.
CREATE TABLE meeting_items (
  id          VARCHAR(13) PRIMARY KEY,
  analysis_id VARCHAR(13) NOT NULL REFERENCES analysis_jobs(id) ON DELETE CASCADE,
  note_id     VARCHAR(13) NOT NULL REFERENCES notes(id) ON DELETE CASCADE,
  kind        VARCHAR(20) NOT NULL CHECK (kind IN ('OVERVIEW','ACTION_ITEM','DECISION')),
  position    INT         NOT NULL,
  content     TEXT        NOT NULL,
  status      VARCHAR(20) NOT NULL DEFAULT 'PROPOSED'
                CHECK (status IN ('PROPOSED','CONFIRMED','REJECTED','DONE')),
  origin      VARCHAR(10) NOT NULL DEFAULT 'AI' CHECK (origin IN ('AI','USER')),
  created_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  UNIQUE (analysis_id, kind, position)
);

-- UNIQUE (meeting_item_id, position)과 CHECK (position BETWEEN 0 AND 2)가 **함께** 항목당 근거
-- 상한 3개와 정렬 결정성을 준다. UNIQUE만 두면 position 0인 행을 서로 다른 세그먼트로 여러 개
-- 넣을 수 있고, CHECK만 두면 같은 position이 중복돼 정렬이 비결정적이 된다. 둘 다 필요하다.
CREATE TABLE meeting_item_evidence (
  id                    VARCHAR(13) PRIMARY KEY,
  meeting_item_id       VARCHAR(13) NOT NULL REFERENCES meeting_items(id) ON DELETE CASCADE,
  transcript_segment_id VARCHAR(13) NOT NULL REFERENCES transcript_segments(id) ON DELETE CASCADE,
  position              INT NOT NULL CHECK (position BETWEEN 0 AND 2),
  created_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at  TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  UNIQUE (meeting_item_id, position),
  UNIQUE (meeting_item_id, transcript_segment_id)
);

-- 노트 삭제 CASCADE가 자식 테이블을 순차 스캔하지 않게 한다(V18이 agent_chats.note_id에서 한 것과
-- 같은 판단). transcript_segment_id 인덱스는 오늘 CASCADE 경로가 없어도 둔다 -- 세그먼트 개별
-- 삭제가 생기는 순간 필요해지고, 지금 넣으면 인덱스 하나이지만 나중이면 잠금이 걸리는 DDL이다.
CREATE INDEX idx_meeting_items_analysis ON meeting_items (analysis_id);
CREATE INDEX idx_meeting_items_note ON meeting_items (note_id);
CREATE INDEX idx_meeting_item_evidence_item ON meeting_item_evidence (meeting_item_id);
CREATE INDEX idx_meeting_item_evidence_segment ON meeting_item_evidence (transcript_segment_id);
