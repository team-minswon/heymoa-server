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

    // EXPIRED 전이를 커밋하면서 409를 던지기 위해 noRollbackFor
    @Transactional(noRollbackFor = [InvitationExpiredException::class])
    operator fun invoke(token: String, userId: String): WorkspaceInvitationResult {
        val digest = invitationTokenCodec.digest(token)
        // 워크스페이스 락을 먼저 잡는다(PRO-69) — id 경로와 같은 이유다
        val workspaceId = workspaceInvitationRepository.findWorkspaceIdByTokenDigest(digest)
            ?: throw InvitationNotFoundException()
        if (memberChange.lock(workspaceId).isDeleting) throw WorkspaceNotFoundException()
        val invitation = workspaceInvitationRepository.findByTokenDigestForUpdate(digest)
            ?.takeIf { it.workspaceId == workspaceId }
            ?: throw InvitationNotFoundException()
        invitationPendingHandler.require(invitation, clock.instant())
        val user = userRepository.findById(userId) ?: throw UserNotFoundException()
        // inviteeEmail은 엔티티가 정규화해 두었다 — 유저 입력인 이쪽만 같은 규칙으로 맞춘다
        if (WorkspaceInvitation.normalizeEmail(user.email) != invitation.inviteeEmail) {
            throw InvitationEmailMismatchException()
        }
        // 생성과 수락이 경합하면 이미 멤버에게 PENDING 초대가 남을 수 있다 — 락 뒤 읽기로 409
        if (workspaceMemberRepository.findByWorkspaceIdAndUserId(invitation.workspaceId, userId) != null) {
            throw AlreadyWorkspaceMemberException()
        }
        if (invitation.inviteeUserId == null) {
            // 미가입자 초대 — 가입 후 첫 수락 시점에 유저를 연결한다
            invitation.assignInvitee(userId)
        }
        workspaceMemberRepository.save(
            WorkspaceMember.create(workspaceId = invitation.workspaceId, userId = userId, role = invitation.role),
        )
        invitation.accept()
        // 초대 대상 연결과 수락 두 변경을 한 번에 저장한다
        val accepted = workspaceInvitationRepository.save(invitation)
        afterCommit { metrics.accepted() }
        // 새 워크스페이스를 구독하게 하고, 초대 알림의 상태를 다시 읽게 한다
        hints.publishAfterCommit(UserEventHint.MembershipChanged(userId, invitation.workspaceId))
        hints.publishAfterCommit(UserEventHint.NotificationsChanged(userId))

        log.info("워크스페이스 초대 토큰 수락 완료: invitationId={}, userId={}", invitation.id, userId)
        return WorkspaceInvitationResult.from(accepted)
    }
}
