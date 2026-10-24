package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.exception.AgentDelegationNotFoundException
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import com.heymoa.workspace.application.WorkspaceAccessHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

/**
 * 워크스페이스 ADMIN 이 그 워크스페이스의 위임 하나를 끊는다(APP-940).
 *
 * **살아 있는 것만 끊는다.** 이미 회수됐거나 만료된 위임은 처음 사유와 상태를 그대로 두고 성공한다 — 본인 회수와 달리 만료된
 * 위임을 관리자 회수로 덮지 않는다. 다른 워크스페이스의 위임은 없는 위임과 같다. 잠그는 것은 위임 행뿐이다(본인 회수와 같다).
 */
@Service
class RevokeWorkspaceAgentDelegationService(
    private val workspaceAccessHandler: WorkspaceAccessHandler,
    private val repository: AgentDelegationRepository,
    private val revocation: AgentDelegationRevocationHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @Transactional
    operator fun invoke(userId: String, workspaceId: String, delegationId: String) {
        workspaceAccessHandler.requireAdmin(workspaceId, userId)
        val delegation = repository.findByIdForUpdate(delegationId)
            ?.takeIf { it.workspaceId == workspaceId }
            ?: throw AgentDelegationNotFoundException()
        val now = clock.instant()
        if (!delegation.isActive(now)) return
        revocation.revoke(listOf(delegation), AgentDelegationRevokeReason.ADMIN, now)
        log.info(
            "관리자 외부 에이전트 위임 회수 완료: userId={}, targetUserId={}, workspaceId={}, delegationId={}, reason=admin",
            userId,
            delegation.userId,
            workspaceId,
            delegationId,
        )
    }
}
