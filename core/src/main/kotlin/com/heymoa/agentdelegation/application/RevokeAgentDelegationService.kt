package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.exception.AgentDelegationNotFoundException
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class RevokeAgentDelegationService(
    private val repository: AgentDelegationRepository,
    private val revocation: AgentDelegationRevocationHandler,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 이미 회수된 것을 다시 회수해도 성공이다 — 두 번 누른 사용자에게 오류를 보일 이유가 없다. */
    @Transactional
    operator fun invoke(userId: String, delegationId: String) {
        val delegation =
            repository.findByIdAndUserIdForUpdate(delegationId, userId) ?: throw AgentDelegationNotFoundException()
        revocation.revoke(listOf(delegation), AgentDelegationRevokeReason.USER, clock.instant())
        log.info("외부 에이전트 위임 회수 완료: userId={}, delegationId={}, reason=user", userId, delegationId)
    }
}
