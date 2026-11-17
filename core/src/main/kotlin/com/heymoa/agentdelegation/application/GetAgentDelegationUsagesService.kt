package com.heymoa.agentdelegation.application

import com.heymoa.agentdelegation.application.dto.AgentDelegationUsagesResult
import com.heymoa.agentdelegation.application.exception.AgentDelegationNotFoundException
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class GetAgentDelegationUsagesService(
    private val repository: AgentDelegationRepository,
    private val queryDao: AgentDelegationQueryDao,
) {
    @Transactional(readOnly = true)
    operator fun invoke(
        userId: String,
        delegationId: String,
        afterOccurredAt: Instant? = null,
        afterUsageId: String? = null,
    ): AgentDelegationUsagesResult {
        if (!repository.existsByIdAndUserId(delegationId, userId)) throw AgentDelegationNotFoundException()
        val page = queryDao.findUsages(delegationId, PAGE_SIZE + 1, afterOccurredAt, afterUsageId)
        val hasMore = page.size > PAGE_SIZE
        return AgentDelegationUsagesResult(if (hasMore) page.take(PAGE_SIZE.toInt()) else page, hasMore)
    }

    companion object {
        const val PAGE_SIZE = 20L
    }
}
