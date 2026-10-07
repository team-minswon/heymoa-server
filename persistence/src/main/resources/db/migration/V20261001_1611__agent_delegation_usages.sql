-- APP-803 (PRO-54): 외부 에이전트 요청의 사용 내역.
--
-- 위임별 요청 상한(분당)을 세고 연결 화면의 「최근 사용 내역」을 그린다. **본문을 담는 열이 없다** —
-- 질문·답·전사·도구 인자는 남기지 않는다(정의의 「계측에서 본문을 수집하지 않는다」). 도구 이름과 결과 건수,
-- 소요 시간, 성공 여부만 남는다.
--
-- 새 표 하나라 기존 행을 건드리지 않는다. 되돌리려면 표를 지우면 된다.
-- ponytail: 보존 기간 없이 쌓인다. 위임당 분당 60행이 상한이라 당장은 작다 — 정리 배치는 행 수가 문제가 될 때 더한다.

CREATE TABLE agent_delegation_usages
(
  id            VARCHAR(13)                 NOT NULL,
  delegation_id VARCHAR(13)                 NOT NULL,
  tool_name     VARCHAR(64),
  outcome       VARCHAR(20)                 NOT NULL,
  result_count  INTEGER,
  duration_ms   BIGINT                      NOT NULL,
  occurred_at   TIMESTAMP(6) WITH TIME ZONE NOT NULL,
  CONSTRAINT pk_agent_delegation_usages PRIMARY KEY (id),
  CONSTRAINT fk_agent_delegation_usages_delegation FOREIGN KEY (delegation_id) REFERENCES agent_delegations (id)
);

-- 상한은 (위임, 최근 1분) 으로 센다. 화면도 위임별 최근 것부터 읽는다.
CREATE INDEX idx_agent_delegation_usages_delegation_occurred ON agent_delegation_usages (delegation_id, occurred_at);
