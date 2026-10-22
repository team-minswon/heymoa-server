package com.heymoa.workspace.application

import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.workspace.application.dto.WorkspaceInvitationResult
import com.heymoa.workspace.application.exception.AlreadyWorkspaceMemberException
import com.heymoa.workspace.application.exception.InvitationAccessDeniedException
import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.domain.WorkspaceMember
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class AcceptWorkspaceInvitationService(
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val invitationPendingHandler: InvitationPendingHandler,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val metrics: WorkspaceInvitationMetrics,
    private val clock: Clock,
    private val hints: UserEventHints,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(noRollbackFor = [InvitationExpiredException::class])
    operator fun invoke(invitationId: String, userId: String): WorkspaceInvitationResult {
        val invitation = workspaceInvitationRepository.findByIdForUpdate(invitationId)
            ?: throw InvitationNotFoundException()
        if (invitation.inviteeUserId != userId) {
            throw InvitationAccessDeniedException()
        }
        invitationPendingHandler.require(invitation, clock.instant())
        // 초대 생성과 수락이 경합하면 이미 멤버인 사용자에게 PENDING 초대가 남을 수 있다.
        // 멤버 INSERT는 커밋 시점까지 밀려 유니크 제약 위반을 여기서 잡을 수 없으므로 락 획득 뒤 읽기로 막는다.
        if (workspaceMemberRepository.findByWorkspaceIdAndUserId(invitation.workspaceId, userId) != null) {
            throw AlreadyWorkspaceMemberException()
        }

        workspaceMemberRepository.save(
            WorkspaceMember.create(
                workspaceId = invitation.workspaceId,
                userId = userId,
                role = invitation.role,
            ),
        )
        invitation.accept()
        val accepted = workspaceInvitationRepository.save(invitation)
        afterCommit { metrics.accepted() }
        // 새 워크스페이스를 구독하게 하고, 초대 알림의 상태를 다시 읽게 한다
        hints.publishAfterCommit(UserEventHint.MembershipChanged(userId, invitation.workspaceId))
        hints.publishAfterCommit(UserEventHint.NotificationsChanged(userId))

        log.info("워크스페이스 초대 수락 완료: invitationId={}, userId={}", invitationId, userId)
        return WorkspaceInvitationResult.from(accepted)
    }
}
