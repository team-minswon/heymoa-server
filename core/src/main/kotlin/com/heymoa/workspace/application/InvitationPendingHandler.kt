package com.heymoa.workspace.application

import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.domain.WorkspaceInvitation
import org.springframework.stereotype.Component
import java.time.Instant

/** 모델이 영속 컨텍스트에 붙어 있지 않아 만료 전이를 던지기 전에 여기서 `save` 합니다. 부르는 쪽의 `noRollbackFor` 가 그 저장을 커밋합니다. */
@Component
class InvitationPendingHandler(
    private val workspaceInvitationRepository: WorkspaceInvitationRepository,
    private val metrics: WorkspaceInvitationMetrics,
    private val hints: UserEventHints,
) {
    fun require(invitation: WorkspaceInvitation, now: Instant) {
        try {
            invitation.requirePendingAt(now)
        } catch (e: InvitationExpiredException) {
            workspaceInvitationRepository.save(invitation)
            afterCommit { metrics.expired() }
            invitation.inviteeUserId?.let { hints.publishAfterCommit(UserEventHint.NotificationsChanged(it)) }
            throw e
        }
    }
}
