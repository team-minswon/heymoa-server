-- APP-776. 초대를 만들 때마다 최근 24시간에 「이 사람이 만든 초대」와 「이 주소로 간 초대」를 센다.
-- 지금 있는 인덱스는 (workspace_id, status) 와 PENDING 부분 유니크·토큰 다이제스트뿐이라 두 count 가
-- 표 전체를 훑는다. 선두 열 + created_at 으로 범위만 읽게 한다.
--
-- CONCURRENTLY 를 안 쓴다 — V20260929_2224 와 같은 판단. 표가 작아 생성은 짧고, 잠금 대기에만 상한을 건다.
-- 되돌리기: 두 인덱스를 DROP 하면 된다. 데이터는 바꾸지 않는다.
SET LOCAL lock_timeout = '5s';

CREATE INDEX idx_workspace_invitations_inviter_created
    ON workspace_invitations (inviter_user_id, created_at);
CREATE INDEX idx_workspace_invitations_email_created
    ON workspace_invitations (invitee_email, created_at);
