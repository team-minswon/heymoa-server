-- APP-148: 미가입자 초대 + 이메일 링크 토큰 + 1일 만료.
-- 초대의 1차 식별자를 가입 유저에서 이메일로 넓힌다. 기존 행의 값은 덮지 않고 컬럼만 추가한다.
ALTER TABLE workspace_invitations ALTER COLUMN invitee_user_id DROP NOT NULL;

ALTER TABLE workspace_invitations ADD COLUMN invitee_email VARCHAR(255);
ALTER TABLE workspace_invitations ADD COLUMN token_digest VARCHAR(64);
ALTER TABLE workspace_invitations ADD COLUMN expires_at TIMESTAMP(6) WITH TIME ZONE;

-- 백필. 이메일은 users에서 가져온다(초대 시점 이메일 원본이 없으므로 현재 값 — 되돌릴 일 없음).
-- token_digest는 과거 초대에 발급된 토큰이 없으므로 어떤 토큰과도 매칭 불가능한 랜덤 값으로 채운다.
-- expires_at은 백필 시점 + 1일 — 기존 PENDING 초대에 새 만료 정책을 그대로 적용하는 선택이며,
-- 하루 안에 처리되지 않으면 만료된다. 되돌리려면 이 컬럼을 늘리면 된다.
UPDATE workspace_invitations i
SET invitee_email = lower(u.email),
    token_digest  = encode(sha256((gen_random_uuid()::text || i.id)::bytea), 'hex'),
    expires_at    = now() + interval '1 day'
FROM users u
WHERE u.id = i.invitee_user_id;

ALTER TABLE workspace_invitations ALTER COLUMN invitee_email SET NOT NULL;
ALTER TABLE workspace_invitations ALTER COLUMN token_digest SET NOT NULL;
ALTER TABLE workspace_invitations ALTER COLUMN expires_at SET NOT NULL;

ALTER TABLE workspace_invitations DROP CONSTRAINT ck_workspace_invitations_status;
ALTER TABLE workspace_invitations
  ADD CONSTRAINT ck_workspace_invitations_status
  CHECK (status IN ('PENDING', 'ACCEPTED', 'DECLINED', 'CANCELED', 'EXPIRED'));

CREATE UNIQUE INDEX uk_workspace_invitations_token_digest
  ON workspace_invitations (token_digest);

-- 중복 PENDING 차단 기준을 user에서 email로 교체 — 미가입자 초대도 같은 규칙에 태운다
DROP INDEX uk_workspace_invitations_pending;
CREATE UNIQUE INDEX uk_workspace_invitations_pending
  ON workspace_invitations (workspace_id, invitee_email)
  WHERE status = 'PENDING';
