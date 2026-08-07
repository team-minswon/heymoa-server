package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceInvitationResult
import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class CancelWorkspaceInvitationService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional(noRollbackFor = [InvitationExpiredException::class])
    operator fun invoke(workspaceId: String, invitationId: String, userId: String): WorkspaceInvitationResult {
        workspaceAccessHandler.requireAdmin(workspaceId, userId)

        val invitation = workspaceInvitationRepository.findByIdForUpdate(invitationId)
            ?: throw InvitationNotFoundException()
        if (invitation.workspaceId != workspaceId) {
            throw InvitationNotFoundException()
        }
        invitation.requirePendingAt(clock.instant())
        invitation.cancel()

        log.info("워크스페이스 초대 취소: invitationId={}, adminUserId={}", invitationId, userId)
        return WorkspaceInvitationResult.from(invitation)
    }
}
