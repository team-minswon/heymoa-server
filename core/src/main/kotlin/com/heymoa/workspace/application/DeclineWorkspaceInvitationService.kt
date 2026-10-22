package com.heymoa.workspace.application

import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.workspace.application.dto.WorkspaceInvitationResult
import com.heymoa.workspace.application.exception.InvitationAccessDeniedException
import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class DeclineWorkspaceInvitationService(
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val invitationPendingHandler: InvitationPendingHandler,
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
        invitation.decline()
        val declined = workspaceInvitationRepository.save(invitation)
        hints.publishAfterCommit(UserEventHint.NotificationsChanged(userId))

        log.info("워크스페이스 초대 거절 완료: invitationId={}, userId={}", invitationId, userId)
        return WorkspaceInvitationResult.from(declined)
    }
}
