-- 여러 도메인의 발행을 한 표로 모은다. 행 하나가 메시지 하나이고, poller 가
-- PENDING 을 집어 보낸 뒤 PUBLISHED 로 굳힌다.
--
-- V45 는 노트 토픽 발행을 **이 반대 방향**(별도 outbox 표 -> 원장 run 행)으로 옮겼다.
-- 그 판단은 발행 대상이 하나일 때의 것이다. 여기는 넷이고, 표를 세우는 값은 발행하는
-- 손을 하나로 두는 것이다. 노트 토픽은 종착지가 Pub/Sub 이라 이 표를 지나지 않는다.

CREATE TABLE outbox_events
(
  -- **TSID 를 안 쓴다.** 외부로 나가는 식별자가 아니다 -- URL·API 응답 어디에도 안 나간다.
  -- 삽입 순서가 곧 id 순서라 정렬의 tiebreaker 가 공짜다: 같은 group_key 안에서 FIFO 로
  -- 나가는 순서가 여기 걸린다.
  id              BIGINT GENERATED ALWAYS AS IDENTITY,

  -- **enum 이 아니라 문자열이다.** 공용 표라 CHECK 을 걸면 이벤트가 늘 때마다 마이그레이션이
  -- 하나씩 붙고, 공용 모듈이 개별 도메인의 이벤트 목록을 알게 된다. 값 집합은 각 도메인이
  -- 자기 enum 으로 든다.
  event_type      VARCHAR(48)                 NOT NULL,

  -- FIFO MessageGroupId 로 그대로 쓴다. 직렬화 단위(note·chat·project)이고 처리 대상과
  -- 다른 값이다. Standard 큐로 가는 이벤트는 비어 있다.
  group_key       VARCHAR(13),
  -- 처리 대상. 여러 표를 가리키므로 **FK 를 못 건다** -- 공용 표가 치르는 값이다.
  aggregate_id    VARCHAR(13)                 NOT NULL,

  -- 보낼 본문 그대로다. **식별자만 싣는다** -- 입력·자격 증명·전사 원문은 받는 쪽이 행에서
  -- 스스로 읽는다(claim-check). 옛 context_outbox_events 가 payload 에 본문을 들고 있던
  -- 자리라 주석이 아니라 크기로 막는다.
  payload         JSONB                       NOT NULL,

  -- **FAILED 가 이 표의 DLQ 다.** 큐 쪽은 maxReceiveCount 를 넘기면 DLQ 로 빠지는데 발행
  -- 쪽에는 그 자리가 없었다. 못 고칠 행 하나가 10초마다 영원히 재시도되며 로그를 채운다.
  -- FAILED 는 사람이 PENDING 으로 되돌리기 전까지 안 집힌다.
  status          VARCHAR(16)                 NOT NULL DEFAULT 'PENDING',

  -- **발행** 재시도 횟수다. 실행 재시도는 SQS 가 ApproximateReceiveCount 로 센다.
  retry_count     INTEGER                     NOT NULL DEFAULT 0,
  -- 예외 **이름**만 남긴다. 메시지를 넣으면 외부 응답 원문이 섞여 그대로 남는다.
  last_error      VARCHAR(200),

  -- **상한이 뜻을 가지려면 백오프가 있어야 한다.** 없으면 SES 가 2분만 흔들려도 10초 주기가
  -- 상한을 금세 태워 멀쩡한 행이 전부 FAILED 로 주차된다.
  next_attempt_at TIMESTAMP(6) WITH TIME ZONE NOT NULL DEFAULT now(),

  created_at      TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at      TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  published_at    TIMESTAMP(6) WITH TIME ZONE,

  CONSTRAINT pk_outbox_events PRIMARY KEY (id),
  CONSTRAINT ck_outbox_events_status CHECK (status IN ('PENDING', 'PUBLISHED', 'FAILED')),
  -- 상태와 시각이 어긋나지 않게 묶는다. ck_context_classification_batch_outbox_events_failure_pair
  -- 와 같은 관례다
  CONSTRAINT ck_outbox_events_published_pair CHECK ((status = 'PUBLISHED') = (published_at IS NOT NULL)),
  CONSTRAINT ck_outbox_events_retry_count CHECK (retry_count >= 0),
  CONSTRAINT ck_outbox_events_payload_size CHECK (length(payload::text) <= 2048)
);

-- poller 가 타는 자리. 발행·격리된 행은 인덱스에서 빠져 표가 커져도 이 조회는 안 느려진다.
CREATE INDEX idx_outbox_events_pending
  ON outbox_events (next_attempt_at, id)
  WHERE status = 'PENDING';
