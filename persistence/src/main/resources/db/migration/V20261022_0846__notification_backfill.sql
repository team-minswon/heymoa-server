SET LOCAL lock_timeout = '5s';

UPDATE notifications n
SET dedupe_key = 'WORKSPACE_INVITATION:' || n.resource_id
WHERE n.type = 'WORKSPACE_INVITATION'
  AND n.dedupe_key IS NULL
  AND NOT EXISTS (SELECT 1
                  FROM notifications d
                  WHERE d.user_id = n.user_id
                    AND d.dedupe_key = 'WORKSPACE_INVITATION:' || n.resource_id)
  AND n.id = (SELECT min(f.id)
              FROM notifications f
              WHERE f.user_id = n.user_id
                AND f.type = 'WORKSPACE_INVITATION'
                AND f.resource_id = n.resource_id);

UPDATE notifications n
SET payload = jsonb_build_object(
        'invitationId', i.id,
        'workspaceId', w.id,
        'workspaceName', w.name,
        'inviterUserId', i.inviter_user_id)
FROM workspace_invitations i
         JOIN workspaces w ON w.id = i.workspace_id
WHERE n.type = 'WORKSPACE_INVITATION'
  AND n.payload IS NULL
  AND i.id = n.resource_id;
