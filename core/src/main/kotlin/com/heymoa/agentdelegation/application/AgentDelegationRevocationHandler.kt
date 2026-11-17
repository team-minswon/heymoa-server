package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.domain.AgentDelegation
import com.heymoa.agentdelegation.domain.AgentDelegationRevokeReason
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Component
class AgentDelegationRevocationHandler(
    private val delegations: AgentDelegationRepository,
    private val credentials: AgentCredentialRepository,
) {
    @Transactional(propagation = Propagation.MANDATORY)
    fun revoke(locked: List<AgentDelegation>, reason: AgentDelegationRevokeReason, now: Instant) {
        if (locked.isEmpty()) return
        locked.forEach {
            it.revoke(reason, now)
            delegations.save(it)
        }
        credentials.deleteByDelegationIds(locked.map { requireNotNull(it.id) })
    }
}
