package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceInvitationResult
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class CancelWorkspaceInvitationService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(workspaceId: String, invitationId: String, userId: String): WorkspaceInvitationResult {
        workspaceAccessHandler.requireAdmin(workspaceId, userId)

        val invitation = workspaceInvitationRepository.findByIdForUpdate(invitationId)
            ?: throw InvitationNotFoundException()
        if (invitation.workspaceId != workspaceId) {
            throw InvitationNotFoundException()
        }
        if (invitation.status != WorkspaceInvitationStatus.PENDING) {
            throw InvitationNotPendingException()
        }
        invitation.cancel()

        log.info("워크스페이스 초대 취소: invitationId={}, adminUserId={}", invitationId, userId)
        return WorkspaceInvitationResult.from(invitation)
    }
}
