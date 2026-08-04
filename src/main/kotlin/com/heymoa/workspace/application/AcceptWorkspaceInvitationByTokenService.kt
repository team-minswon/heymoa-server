package com.heymoa.workspace.application

import com.heymoa.user.application.UserRepository
import com.heymoa.user.application.exception.UserNotFoundException
import com.heymoa.workspace.application.dto.WorkspaceInvitationResult
import com.heymoa.workspace.application.exception.AlreadyWorkspaceMemberException
import com.heymoa.workspace.application.exception.InvitationEmailMismatchException
import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.application.exception.InvitationNotFoundException
import com.heymoa.workspace.application.exception.InvitationNotPendingException
import com.heymoa.workspace.domain.WorkspaceInvitation
import com.heymoa.workspace.domain.WorkspaceInvitationStatus
import com.heymoa.workspace.domain.WorkspaceMember
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class AcceptWorkspaceInvitationByTokenService(
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val userRepository: UserRepository,
    private val invitationTokenCodec: InvitationTokenCodec,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // EXPIRED 전이를 커밋하면서 409를 던지기 위해 noRollbackFor
    @Transactional(noRollbackFor = [InvitationExpiredException::class])
    operator fun invoke(token: String, userId: String): WorkspaceInvitationResult {
        val invitation = workspaceInvitationRepository.findByTokenDigestForUpdate(invitationTokenCodec.digest(token))
            ?: throw InvitationNotFoundException()
        expireIfNeeded(invitation)
        if (invitation.status != WorkspaceInvitationStatus.PENDING) {
            throw InvitationNotPendingException()
        }
        val user = userRepository.findById(userId) ?: throw UserNotFoundException()
        if (user.email.trim().lowercase() != invitation.inviteeEmail) {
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
            WorkspaceMember(workspaceId = invitation.workspaceId, userId = userId, role = invitation.role),
        )
        invitation.accept()

        log.info("토큰으로 초대 수락: invitationId={}, userId={}", invitation.id, userId)
        return WorkspaceInvitationResult.from(invitation)
    }

    private fun expireIfNeeded(invitation: WorkspaceInvitation) {
        if (invitation.status == WorkspaceInvitationStatus.PENDING && invitation.isExpired(clock.instant())) {
            invitation.expire()
            throw InvitationExpiredException()
        }
    }
}
