package com.heymoa.workspace.application

import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.domain.WorkspaceInvitation
import org.springframework.stereotype.Component
import java.time.Instant

/**
 * 대기 중인 초대만 통과시킨다. 수락·거절·취소 서비스가 공유한다(APP-997).
 *
 * 만료된 PENDING 은 [WorkspaceInvitation.requirePendingAt] 이 EXPIRED 로 전이시킨 뒤 거절한다. 모델이 영속 컨텍스트에 안 붙어
 * 있어 변경 감지가 그 전이를 커밋하지 못하므로, **던지기 전에 여기서 `save` 한다.** 호출 서비스의
 * `@Transactional(noRollbackFor = [InvitationExpiredException::class])` 가 그 저장을 커밋으로 잇는다.
 */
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
            // 예외를 던져도 부르는 쪽의 noRollbackFor 가 만료 전이를 커밋하므로 힌트도 커밋 뒤에 나간다
            invitation.inviteeUserId?.let { hints.publishAfterCommit(UserEventHint.NotificationsChanged(it)) }
            throw e
        }
    }
}
