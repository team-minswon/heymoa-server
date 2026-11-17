package com.heymoa.workspace.application

import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.user.application.UserRepository
import com.heymoa.user.application.exception.UserNotFoundException
import com.heymoa.workspace.application.dto.WorkspaceInvitationResult
import com.heymoa.workspace.application.exception.AlreadyWorkspaceMemberException
import com.heymoa.workspace.application.exception.InvitationEmailMismatchException
import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceMember
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class AcceptWorkspaceInvitationByTokenService(
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val invitationPendingHandler: InvitationPendingHandler,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val userRepository: UserRepository,
    private val invitationTokenCodec: InvitationTokenCodec,
    private val metrics: WorkspaceInvitationMetrics,
    private val clock: Clock,
    private val hints: UserEventHints,
    private val memberChange: WorkspaceMemberChangeHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // EXPIRED 전이를 커밋하면서 409를 던지려고 noRollbackFor 를 둡니다
    @Transactional(noRollbackFor = [InvitationExpiredException::class])
    operator fun invoke(token: String, userId: String): WorkspaceInvitationResult {
        val digest = invitationTokenCodec.digest(token)
        val workspaceId = workspaceInvitationRepository.findWorkspaceIdByTokenDigest(digest)
            ?: throw InvitationNotFoundException()
        if (memberChange.lock(workspaceId).isDeleting) throw WorkspaceNotFoundException()
        val invitation = workspaceInvitationRepository.findByTokenDigestForUpdate(digest)
            ?.takeIf { it.workspaceId == workspaceId }
            ?: throw InvitationNotFoundException()
        invitationPendingHandler.require(invitation, clock.instant())
        val user = userRepository.findById(userId) ?: throw UserNotFoundException()
        if (WorkspaceInvitation.normalizeEmail(user.email) != invitation.inviteeEmail) {
            throw InvitationEmailMismatchException()
        }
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

        log.info("워크스페이스 초대 토큰 수락 완료: invitationId={}, userId={}", invitation.id, userId)
        return WorkspaceInvitationResult.from(accepted)
    }
}
