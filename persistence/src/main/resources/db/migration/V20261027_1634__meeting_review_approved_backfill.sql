SET LOCAL lock_timeout = '5s';

INSERT INTO outbox_events (event_type, group_key, aggregate_id, payload, status, retry_count, next_attempt_at,
                           created_at, updated_at)
SELECT 'MEETING_REVIEW_APPROVED',
       NULL,
       latest.project_id,
       jsonb_build_object(
         'projectId', latest.project_id,
         'workspaceId', p.workspace_id,
         'noteId', latest.note_id,
         'approvalVersion', latest.approval_version,
         'approvedBy', COALESCE(approver.user_id, admin.user_id),
         'approvedAt', to_char(latest.created_at AT TIME ZONE 'UTC', 'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')
       ),
       'PENDING',
       0,
       now(),
       now(),
       now()
FROM (SELECT DISTINCT ON (a.project_id) a.project_id, a.note_id, a.approved_by, a.approval_version, a.created_at
      FROM meeting_approvals a
      WHERE a.note_id IS NOT NULL
      ORDER BY a.project_id, a.approval_version DESC) latest
       JOIN projects p ON p.id = latest.project_id
       LEFT JOIN workspace_members approver
                 ON approver.workspace_id = p.workspace_id AND approver.user_id = latest.approved_by
       LEFT JOIN LATERAL (SELECT m.user_id
                          FROM workspace_members m
                          WHERE m.workspace_id = p.workspace_id
                            AND m.role = 'ADMIN'
                          ORDER BY m.created_at, m.id
                          LIMIT 1) admin ON TRUE
WHERE COALESCE(approver.user_id, admin.user_id) IS NOT NULL;
