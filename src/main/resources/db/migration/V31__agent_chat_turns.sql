-- 턴이 DB 행이 된다.
--
-- 지금은 "턴 = HTTP 연결"이라 탭을 닫으면 답이 통째로 사라진다. 최종 답변 행이 답이 완성됐을
-- 때만 쓰이기 때문이다. 턴을 행으로 만들어 연결과 수명을 가른다.
-- 연결은 이 표 어디에도 안 나온다 -- 그게 요점이다.
--
-- 되돌리기: DROP TABLE agent_chat_turns 와 아래 두 DROP COLUMN 으로 스키마는 되돌아간다.
-- 진행 중이던 턴은 못 되돌리는데, 되돌리는 시점에 그 실행은 이미 죽어 있으므로 잃을 것이 없다.

-- ── 1. 턴 ────────────────────────────────────────────────────
CREATE TABLE agent_chat_turns
(
  id           VARCHAR(13)                 NOT NULL,
  chat_id      VARCHAR(13)                 NOT NULL,
  status       VARCHAR(20)                 NOT NULL,
  -- FAILED 일 때만 채운다. retryable 은 컬럼으로 안 둔다 -- server 의 TurnFailureCode 가
  -- 정하고 응답에서 파생한다. 저장하면 정책이 바뀔 때 옛 행이 옛 정책으로 굳는다.
  failure_code VARCHAR(40),
  -- 이 턴이 번호 블록을 떼기 직전의 대화 커서. 재진입이 여기서부터 이어받는다.
  -- 이 이슈는 자리까지다 -- 값을 실제로 발급하고 소비하는 것은 APP-485 다.
  start_seq    BIGINT                      NOT NULL,
  -- 델타의 누적본. **이 이슈는 컬럼만 만들고 안 쓴다.**
  -- APP-485 가 이것을 걷는다(좌표 없는 글자 덩어리라 번호 붙은 프레임과 한 스트림에 못 섞인다).
  -- 그 근거는 번호가 생긴 뒤에야 성립하는데, 여기서 안 만들면 그쪽 마이그레이션이
  -- 없는 컬럼을 지우게 된다.
  partial_text TEXT,
  created_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  -- 마지막 진전 시각. 워치독의 유일한 근거다 -- "총 실행 시간"이 아니다.
  -- 그래야 오래 도는 정상 턴과 멈춘 좀비가 갈린다.
  updated_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_agent_chat_turns PRIMARY KEY (id),
  CONSTRAINT fk_agent_chat_turns_chat FOREIGN KEY (chat_id) REFERENCES agent_chats (id) ON DELETE CASCADE
);

-- 대화당 도는 턴 하나. 도는 중에 또 보내면 409 로 막힌다.
--
-- WAITING_APPROVAL 을 지금은 아무도 세팅하지 않는다(APP-487 에서 붙는다). 그래도 미리 넣는다 --
-- 나중에 부분 인덱스를 갈면 **그 사이 진입한 턴이 제약 없이 샌다.**
CREATE UNIQUE INDEX uq_agent_chat_turns_live
  ON agent_chat_turns (chat_id)
  WHERE status IN ('IN_PROGRESS', 'WAITING_APPROVAL');

-- 워치독 전용. 확정된 턴은 계속 쌓이지만 색인 대상이 아니다.
CREATE INDEX ix_agent_chat_turns_stale
  ON agent_chat_turns (updated_at)
  WHERE status = 'IN_PROGRESS';

-- lastTurn 조회 -- 대화의 마지막 턴 하나.
CREATE INDEX ix_agent_chat_turns_chat_created
  ON agent_chat_turns (chat_id, created_at DESC);

-- ── 2. 대화 스코프 커서의 자리 ───────────────────────────────
-- seq 의 고수위. **이 이슈는 자리와 기본값까지다** -- 발급도 소비도 APP-485 것이다.
ALTER TABLE agent_chats
  ADD COLUMN last_seq BIGINT NOT NULL DEFAULT 0;

-- ── 3. 메시지가 어느 실행 소속인가 ───────────────────────────
-- 실패한 턴의 도구 행이 어디 소속인지 알아야 화면을 그리고, 재시도했을 때 앞 시도의 기록과
-- 이번 시도가 안 섞인다. chat_id 는 턴을 타고 가면 되므로 그대로 둔다.
--
-- nullable 인 이유: 이 마이그레이션 전에 만들어진 행에는 값이 없다. 새 코드는 항상 채운다.
--
-- ON DELETE SET NULL -- 턴을 지워도 메시지 행은 남아야 한다. **대화 기록이 실행 기록보다
-- 오래 산다.** CASCADE 로 두면 실행 정리가 대화 내용을 지운다.
ALTER TABLE agent_chat_messages
  ADD COLUMN turn_id VARCHAR(13);

ALTER TABLE agent_chat_messages
  ADD CONSTRAINT fk_agent_chat_messages_turn
    FOREIGN KEY (turn_id) REFERENCES agent_chat_turns (id) ON DELETE SET NULL;
