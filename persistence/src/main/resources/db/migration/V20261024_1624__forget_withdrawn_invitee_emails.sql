UPDATE workspace_invitations i
SET invitee_email = 'deleted+' || u.id || '@deleted.heymoa.invalid',
    updated_at    = now()
FROM users u
WHERE i.invitee_user_id = u.id
  AND u.deleted_at IS NOT NULL
  AND i.invitee_email <> 'deleted+' || u.id || '@deleted.heymoa.invalid';
