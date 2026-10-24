-- 이미 탈퇴한 사람에게 온 초대의 받는 주소를 사용자 행과 같은 자리표시로 바꾼다(PRO-69, APP-1420). 탈퇴 트랜잭션은 이제 같은 일을
-- 하지만(WorkspaceInvitationRepository.expireAndForgetInvitee) 그 전에 탈퇴한 사람의 실제 주소가 초대 행에 남아 있다.
-- 원래 주소는 버린다 — 지우는 것이 목적이라 남길 자리를 두지 않는다. 되돌릴 수 없다.
-- 안 건드리는 것: 가입자와 이어지지 않은 초대(invitee_user_id 가 null). 탈퇴자 주소는 이미 users 에서 지워져 맞댈 값이 없다.
UPDATE workspace_invitations i
SET invitee_email = 'deleted+' || u.id || '@deleted.heymoa.invalid',
    updated_at    = now()
FROM users u
WHERE i.invitee_user_id = u.id
  AND u.deleted_at IS NOT NULL
  AND i.invitee_email <> 'deleted+' || u.id || '@deleted.heymoa.invalid';
