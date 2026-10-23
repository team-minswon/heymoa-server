-- 워크스페이스 삭제 상태 기계(PRO-69, APP-1380). 삭제는 유예 없이 ACTIVE → DELETING 으로 들어가 접근을 막고(멤버 행을 그 자리에서
-- 지운다), 아웃박스 WORKSPACE_DELETED 가 노트를 하나씩 지운 뒤 마지막 트랜잭션에서 프로젝트·워크스페이스 행을 지운다. DELETING 에서
-- ACTIVE 로 돌아가지 않는다. 행이 사라지면 삭제가 끝난 것이다.
-- 되돌리기: 두 열과 CHECK 를 지우면 된다. DELETING 인 행이 있으면 그 워크스페이스는 이미 멤버가 없어 되살릴 수 없다.
ALTER TABLE workspaces
  ADD COLUMN status         VARCHAR(10) NOT NULL DEFAULT 'ACTIVE',
  ADD COLUMN deleting_since TIMESTAMP(6) WITH TIME ZONE,
  ADD CONSTRAINT ck_workspaces_status CHECK (status IN ('ACTIVE', 'DELETING')),
  ADD CONSTRAINT ck_workspaces_deleting_since CHECK ((status = 'DELETING') = (deleting_since IS NOT NULL));

CREATE INDEX idx_workspaces_deleting ON workspaces (deleting_since) WHERE status = 'DELETING';

-- 멤버·초대는 워크스페이스 안의 자식이고 DB 밖 부수효과가 없다. 마지막 트랜잭션이 워크스페이스 행 하나를 지우면 같이 사라지게
-- CASCADE 로 맞춘다(용어·게스트는 이미 CASCADE). 되돌리기: 같은 이름으로 ON DELETE 없이 다시 건다.
ALTER TABLE workspace_members
  DROP CONSTRAINT fk_workspace_members_workspace,
  ADD CONSTRAINT fk_workspace_members_workspace FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE;

ALTER TABLE workspace_invitations
  DROP CONSTRAINT fk_workspace_invitations_workspace,
  ADD CONSTRAINT fk_workspace_invitations_workspace
    FOREIGN KEY (workspace_id) REFERENCES workspaces (id) ON DELETE CASCADE;

-- 워크스페이스 삭제가 채팅을 워크스페이스로 찾는다. 지금은 (user_id, …) 색인뿐이다
CREATE INDEX idx_agent_chats_workspace_id ON agent_chats (workspace_id);
