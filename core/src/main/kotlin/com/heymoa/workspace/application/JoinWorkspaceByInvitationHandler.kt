package com.heymoa.workspace.application

import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.workspace.application.exception.AlreadyWorkspaceMemberException
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceMember
import org.springframework.stereotype.Component

@Component
class JoinWorkspaceByInvitationHandler(
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val metrics: WorkspaceInvitationMetrics,
    private val hints: UserEventHints,
) {
    fun join(invitation: WorkspaceInvitation, userId: String): WorkspaceInvitation {
        // 멤버 INSERT는 커밋 시점까지 밀려 유니크 위반을 여기서 잡을 수 없으므로 락 획득 뒤 읽기로 막습니다.
        if (workspaceMemberRepository.findByWorkspaceIdAndUserId(invitation.workspaceId, userId) != null) {
            throw AlreadyWorkspaceMemberException()
        }
        if (invitation.inviteeUserId == null) {
            invitation.assignInvitee(userId)
        }
        workspaceMemberRepository.save(
            WorkspaceMember.create(workspaceId = invitation.workspaceId, userId = userId, role = invitation.role),
        )
        invitation.accept()
        val accepted = workspaceInvitationRepository.save(invitation)
        afterCommit { metrics.accepted() }
        hints.publishAfterCommit(UserEventHint.MembershipChanged(userId, invitation.workspaceId))
        hints.publishAfterCommit(UserEventHint.NotificationsChanged(userId))
        return accepted
    }
}
