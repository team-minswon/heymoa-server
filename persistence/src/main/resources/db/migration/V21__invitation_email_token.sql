DO $$
DECLARE conflicting text;
BEGIN
    SELECT string_agg(e, ', ') INTO conflicting
    FROM (SELECT lower(email) AS e FROM users GROUP BY lower(email) HAVING count(*) > 1) d;

    IF conflicting IS NOT NULL THEN
        RAISE EXCEPTION
            '케이스만 다른 사용자 이메일이 있어 lower(email) 유니크 인덱스를 만들 수 없습니다: %. '
            '해당 계정을 병합하거나 정리한 뒤 다시 배포하세요.', conflicting;
    END IF;
END $$;

ALTER TABLE workspace_invitations ALTER COLUMN invitee_user_id DROP NOT NULL;

ALTER TABLE workspace_invitations ADD COLUMN invitee_email VARCHAR(255);
ALTER TABLE workspace_invitations ADD COLUMN token_digest VARCHAR(64);
ALTER TABLE workspace_invitations ADD COLUMN expires_at TIMESTAMP(6) WITH TIME ZONE;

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

DROP INDEX uk_workspace_invitations_pending;
CREATE UNIQUE INDEX uk_workspace_invitations_pending
  ON workspace_invitations (workspace_id, invitee_email)
  WHERE status = 'PENDING';

CREATE UNIQUE INDEX uk_users_email_lower ON users (lower(email));
