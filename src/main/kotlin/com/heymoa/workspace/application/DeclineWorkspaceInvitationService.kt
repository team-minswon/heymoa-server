package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceInvitationResult
import com.heymoa.workspace.application.exception.InvitationAccessDeniedException
import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class DeclineWorkspaceInvitationService(
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(noRollbackFor = [InvitationExpiredException::class])
    operator fun invoke(invitationId: String, userId: String): WorkspaceInvitationResult {
        val invitation = workspaceInvitationRepository.findByIdForUpdate(invitationId)
            ?: throw InvitationNotFoundException()
        if (invitation.inviteeUserId != userId) {
            throw InvitationAccessDeniedException()
        }
        expireIfNeeded(invitation)
        if (invitation.status != WorkspaceInvitationStatus.PENDING) {
            throw InvitationNotPendingException()
        }
        invitation.decline()

        log.info("워크스페이스 초대 거절: invitationId={}, userId={}", invitationId, userId)
        return WorkspaceInvitationResult.from(invitation)
    }

    private fun expireIfNeeded(invitation: WorkspaceInvitation) {
        if (invitation.status == WorkspaceInvitationStatus.PENDING && invitation.isExpired(clock.instant())) {
            invitation.expire()
            throw InvitationExpiredException()
        }
    }
}
