package com.heymoa.workspace.application

import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.domain.UserEventHint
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
    private val invitationPendingHandler: InvitationPendingHandler,
    private val clock: Clock,
    private val hints: UserEventHints,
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
        invitationPendingHandler.require(invitation, clock.instant())
        invitation.cancel()
        val canceled = workspaceInvitationRepository.save(invitation)
        // 받는 사람의 초대 알림 상태가 바뀐다. 미가입자 초대는 볼 사람이 없다
        invitation.inviteeUserId?.let { hints.publishAfterCommit(UserEventHint.NotificationsChanged(it)) }

        log.info("워크스페이스 초대 취소 완료: invitationId={}, userId={}", invitationId, userId)
        return WorkspaceInvitationResult.from(canceled)
    }
}
