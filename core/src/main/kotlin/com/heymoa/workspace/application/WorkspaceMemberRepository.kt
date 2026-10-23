package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole

interface WorkspaceMemberRepository {
    fun save(workspaceMember: WorkspaceMember): WorkspaceMember

    fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMember?

    /**
     * 멤버 행을 `FOR SHARE` 로 읽는다(PRO-69). 노트를 잠그고 쓰는 길(녹음 시작 등)이 부른다 — 멤버 행을 지우는 탈퇴·워크스페이스
     * 삭제가 이 읽기 뒤에 줄 서므로, 삭제가 커밋되면 쓰기는 「멤버 아님」을 보고, 쓰기가 먼저면 삭제가 그 결과(열린 세션)를 본다.
     */
    fun findByWorkspaceIdAndUserIdForShare(workspaceId: String, userId: String): WorkspaceMember?

    /** [userIds] 중 [workspaceId] 의 멤버인 사람만 한 번에 읽습니다. */
    fun findMemberUserIds(workspaceId: String, userIds: Collection<String>): Set<String>

    fun delete(workspaceMember: WorkspaceMember)

    /** 가입 순(같으면 id 순). 승계 기본값이 첫 사람이다(PRO-69). */
    fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceMember>

    /** 지운 행을 지금 DB 에 보낸다 — 뒤따르는 조회가 그 DELETE 가 기다린 쓰기를 보게(PRO-69). */
    fun flush()

    fun countByWorkspaceIdAndRole(workspaceId: String, role: WorkspaceMemberRole): Long

    /** [role] 인 멤버 중 가장 먼저 들어온 사람. 같은 시각이면 id 순입니다. */
    fun findFirstUserIdByRole(workspaceId: String, role: WorkspaceMemberRole): String?
}
