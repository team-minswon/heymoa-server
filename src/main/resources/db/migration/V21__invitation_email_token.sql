-- APP-148: 미가입자 초대 + 이메일 링크 토큰 + 1일 만료.
-- 초대의 1차 식별자를 가입 유저에서 이메일로 넓힌다. 기존 행의 값은 덮지 않고 컬럼만 추가한다.

-- 이 마이그레이션이 만드는 유니크 인덱스 둘(uk_users_email_lower, uk_workspace_invitations_pending)은
-- lower(email) 기준이라, 케이스만 다른 계정이 이미 있으면 중복 키로 실패해 기동이 막힌다.
-- 그런 행이 생길 경로는 없다고 본다 — 로그인은 (provider, accountId)로 사용자를 찾고 구글 계정
-- 이메일은 케이스를 구분하지 않는다. 다만 **스키마가 그것을 강제한 적은 없어** 확인되지 않은
-- 전제이므로 여기서 먼저 검출한다. 걸리면 계정 병합은 사람이 판단할 일이라 자동으로 고치지 않고
-- 무엇이 걸렸는지 알려주고 멈춘다.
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

-- 초대 생성이 가입자를 대소문자 무시로 조회(findByEmailIgnoreCase)하므로 유일성도 같은 기준으로
-- 강제한다 — 케이스만 다른 두 계정이 있으면 단건 조회가 깨진다. 기존 데이터에 그런 행이 있는지는
-- 이 파일 맨 위의 검출 블록이 본다. 기존 uk_users_email(정확 일치)은 이 인덱스에 포함되는 더 약한
-- 제약이지만, 엔티티 매핑이 참조하므로 그대로 둔다.
CREATE UNIQUE INDEX uk_users_email_lower ON users (lower(email));
