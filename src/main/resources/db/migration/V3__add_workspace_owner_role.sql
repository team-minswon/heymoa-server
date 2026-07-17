DO $$
BEGIN
  IF EXISTS (
    SELECT 1
    FROM workspaces w
    WHERE NOT EXISTS (
      SELECT 1
      FROM workspace_members wm
      WHERE wm.workspace_id = w.id
    )
  ) THEN
    RAISE EXCEPTION 'orphan workspace exists';
  END IF;
END
$$;

ALTER TABLE workspace_members DROP CONSTRAINT ck_workspace_members_role;

ALTER TABLE workspace_members
  ADD CONSTRAINT ck_workspace_members_role
    CHECK (role IN ('OWNER', 'ADMIN', 'MEMBER'));

WITH ranked_members AS (
  SELECT
    id,
    ROW_NUMBER() OVER (
      PARTITION BY workspace_id
      ORDER BY
        CASE role WHEN 'ADMIN' THEN 0 ELSE 1 END,
        created_at ASC,
        id ASC
    ) AS owner_rank
  FROM workspace_members
)
UPDATE workspace_members wm
SET role = 'OWNER'
FROM ranked_members ranked
WHERE wm.id = ranked.id
  AND ranked.owner_rank = 1;

CREATE UNIQUE INDEX uk_workspace_members_workspace_owner
  ON workspace_members (workspace_id)
  WHERE role = 'OWNER';

ALTER TABLE users
  ALTER COLUMN default_workspace_id DROP NOT NULL;
