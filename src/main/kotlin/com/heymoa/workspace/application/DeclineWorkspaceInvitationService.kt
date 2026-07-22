package com.heymoa.workspace.application

import com.heymoa.workspace.application.dto.WorkspaceInvitationResult
import com.heymoa.workspace.application.exception.InvitationAccessDeniedException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional

@Service
class DeclineWorkspaceInvitationService(private val workspaceInvitationRepository: WorkspaceInvitationRepository) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(invitationId: String, userId: String): WorkspaceInvitationResult {
        val invitation = workspaceInvitationRepository.findByIdForUpdate(invitationId)
            ?: throw InvitationNotFoundException()
        if (invitation.inviteeUserId != userId) {
            throw InvitationAccessDeniedException()
        }
        if (invitation.status != WorkspaceInvitationStatus.PENDING) {
            throw InvitationNotPendingException()
        }
        invitation.decline()

        log.info("워크스페이스 초대 거절: invitationId={}, userId={}", invitationId, userId)
        return WorkspaceInvitationResult.from(invitation)
    }
}
