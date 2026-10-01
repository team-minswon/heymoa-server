package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentDelegationResult
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Clock

@Service
class GetAgentDelegationsService(private val queryDao: AgentDelegationQueryDao, private val clock: Clock) {
    @Transactional(readOnly = true)
    operator fun invoke(userId: String): List<AgentDelegationResult> {
        val now = clock.instant()
        return queryDao.findAllByUserId(userId).map { AgentDelegationResult.from(it, now) }
    }
}
