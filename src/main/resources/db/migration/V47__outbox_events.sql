-- 여러 도메인의 발행을 한 표로 모은다. 행 하나가 메시지 하나이고, poller 가
-- published_at IS NULL 을 집어 보낸 뒤 표시한다.
--
-- V45 는 노트 토픽 발행을 **이 반대 방향**(별도 outbox 표 -> 원장 run 행)으로 옮겼다.
-- 그 판단은 발행 대상이 하나일 때의 것이다. 여기는 넷이고, 표를 세우는 값은 발행하는
-- 손을 하나로 두는 것이다. 노트 토픽은 종착지가 Pub/Sub 이라 이 표를 지나지 않는다.

CREATE TABLE outbox_events
(
  id           VARCHAR(13)                 NOT NULL,
  event_type   VARCHAR(48)                 NOT NULL,

  -- **그룹과 대상은 다른 값이다.** FIFO 큐의 MessageGroupId 는 직렬화 단위(note·chat·
  -- project)이고 처리 대상은 그 안의 잡이다. 한 열로 담으려다 실패해서 갈랐다.
  -- Standard 큐로 가는 이벤트는 group_key 가 없다.
  group_key    VARCHAR(13),
  aggregate_id VARCHAR(13)                 NOT NULL,

  -- **본문 열이 없는 것이 claim-check 다.** event_type 과 aggregate_id 로 받는 쪽이 행을
  -- 찾아 입력을 스스로 읽는다. 열을 두면 거기에 입력이 실리기 시작하고, 그러면 재시도
  -- 때 낡은 입력이 나가고 DLQ 와 로그에 원문이 남는다. 여러 표를 가리키므로 FK 는 못 건다.

  -- **발행** 재시도 횟수다. 실행 재시도는 SQS 가 ApproximateReceiveCount 로 세고
  -- maxReceiveCount 에서 DLQ 로 보낸다. 둘을 한 열에 섞으면 진단이 안 된다.
  attempts     INTEGER                     NOT NULL DEFAULT 0,
  last_error   TEXT,

  created_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  updated_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  published_at TIMESTAMP(6) WITH TIME ZONE,

  CONSTRAINT pk_outbox_events PRIMARY KEY (id),
  CONSTRAINT ck_outbox_events_attempts CHECK (attempts >= 0)
);

-- poller 가 타는 자리. 발행된 행은 인덱스에서 빠져 표가 커져도 이 조회는 안 느려진다.
CREATE INDEX idx_outbox_events_unpublished
  ON outbox_events (created_at, id)
  WHERE published_at IS NULL;
