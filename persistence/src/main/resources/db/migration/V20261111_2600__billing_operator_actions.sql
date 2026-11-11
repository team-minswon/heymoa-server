-- 결제 운영 명령의 감사 기록(PRO-75, APP-1576). 수동 확인을 끝내는 확정 명령·「확인함」·운영자 환불이 한 줄씩 남긴다. 추가만 한다(코드에 고치거나 지우는
-- 경로가 없다). 상태를 바꾸는 명령은 같은 TX 에서 쓰므로 이 줄이 없으면 그 변경도 없다. 「확인함」은 이 줄이 곧 확인 표시다(다른 표에 열을 더하지 않는다).
-- (operator_user_id, request_key) 유일 — 같은 요청을 두 번 보내면 같은 줄을 돌려준다. 공간·사용자 FK 는 다른 billing 표처럼 두지 않는다(논리 참조).
-- 새 표만 만든다. 되돌리려면 표를 DROP 하면 된다(감사 기록과 확인 표시가 함께 사라진다).
CREATE TABLE billing_operator_actions
(
  id                 VARCHAR(13)  NOT NULL,
  operator_user_id   VARCHAR(13)  NOT NULL,
  action             VARCHAR(30)  NOT NULL,
  target_kind        VARCHAR(30)  NOT NULL,
  target_id          VARCHAR(13)  NOT NULL,
  workspace_id       VARCHAR(13),
  subscription_id    VARCHAR(13),
  reason             VARCHAR(500) NOT NULL,
  pg_transaction_key TEXT,
  request_key        VARCHAR(100) NOT NULL,
  created_at         TIMESTAMPTZ  NOT NULL,
  CONSTRAINT pk_billing_operator_actions PRIMARY KEY (id),
  CONSTRAINT uq_billing_operator_actions_request UNIQUE (operator_user_id, request_key),
  CONSTRAINT ck_billing_operator_actions_action CHECK (action IN (
    'ATTEMPT_APPROVED', 'ATTEMPT_NOT_APPROVED', 'REFUND_COMPLETED', 'REFUND_NOT_COMPLETED', 'ACKNOWLEDGE', 'REQUEST_REFUND')),
  CONSTRAINT ck_billing_operator_actions_target CHECK (target_kind IN (
    'ATTEMPT', 'REFUND', 'SETUP', 'REMOTE_TRANSACTION', 'KEY_DELETION')),
  CONSTRAINT ck_billing_operator_actions_reason CHECK (char_length(reason) >= 1)
);

-- 「확인함」으로 목록·감시 건수에서 빼는 NOT EXISTS 와 대상별 감사 조회
CREATE INDEX ix_billing_operator_actions_target ON billing_operator_actions (target_kind, target_id);
