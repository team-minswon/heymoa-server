package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceMemberProjection

interface WorkspaceMemberQueryDao {
    fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceMemberProjection>

    fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMemberProjection?

    /**
     * 사람마다 [workspaceId] 에서 보이는 이름(표시 이름, 없으면 계정 이름)입니다(APP-1204).
     * **멤버가 아니어도 계정이 있으면 계정 이름으로 돌려줍니다** — 떠난 사람도 그 회의에 있었던 것은 사실이라
     * 지난 참여·담당 기록에서 이름이 빠지면 안 됩니다. 계정이 없는 id 만 결과에서 빠집니다.
     */
    fun findNames(workspaceId: String, userIds: Collection<String>): Map<String, String>
}
