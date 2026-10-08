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
    /**
     * 맡긴 사람만 본다. 같은 워크스페이스의 ADMIN 도 남의 내역은 못 본다(제품 정의) — 남의 위임은 없는 것과 같다.
     * 회수·만료된 연결의 내역도 보인다. 무엇을 읽혔는지는 끊은 뒤에도 확인할 수 있어야 한다.
     *
     * 커서는 둘을 함께 받는다. 하나만 오면 처음부터다(선례: 알림 목록).
     */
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
