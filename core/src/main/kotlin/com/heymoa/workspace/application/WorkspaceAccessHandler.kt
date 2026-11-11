package com.heymoa.workspace.application

import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.stereotype.Component

@Component
class WorkspaceAccessHandler(private val workspaceMemberRepository: WorkspaceMemberRepository) {
    fun requireMember(workspaceId: String, userId: String): WorkspaceMember =
        workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, userId)
            ?: throw WorkspaceNotFoundException()

    /**
     * [requireMember] 와 같고 멤버 행을 `FOR SHARE` 로 잡는다. 멤버 행을 지우는 나가기·추방·탈퇴가 이 트랜잭션 뒤에 줄 서므로, 그
     * 사람 몫으로 남기는 행(대화 등)이 이탈 정리를 비껴가지 않는다(APP-1415).
     */
    fun requireMemberForShare(workspaceId: String, userId: String): WorkspaceMember =
        workspaceMemberRepository.findByWorkspaceIdAndUserIdForShare(workspaceId, userId)
            ?: throw WorkspaceNotFoundException()

    fun isAdmin(workspaceId: String, userId: String): Boolean =
        workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, userId)?.role == WorkspaceMemberRole.ADMIN

    fun requireAdmin(workspaceId: String, userId: String): WorkspaceMember {
        val member = requireMember(workspaceId, userId)
        if (member.role != WorkspaceMemberRole.ADMIN) {
            throw WorkspaceAccessDeniedException()
        }
        return member
    }
}
