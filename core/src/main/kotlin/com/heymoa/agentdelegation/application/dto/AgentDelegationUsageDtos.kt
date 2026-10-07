package com.heymoa.agentdelegation.application.dto

import com.heymoa.agentdelegation.domain.AgentDelegationUsageOutcome
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/** 사용 내역 한 줄. 도구를 부른 요청만 나온다 — 조회가 도구 이름이 있는 행으로 거른다. */
data class AgentDelegationUsageProjection @QueryProjection constructor(
    val usageId: String,
    val toolName: String,
    val outcome: AgentDelegationUsageOutcome,
    val resultCount: Int?,
    val occurredAt: Instant,
)

/** [hasMore] 는 한 건 더 읽어 정한다(선례: 알림 목록). */
data class AgentDelegationUsagesResult(val items: List<AgentDelegationUsageProjection>, val hasMore: Boolean) {
    val nextOccurredAt: Instant? get() = if (hasMore) items.lastOrNull()?.occurredAt else null

    val nextUsageId: String? get() = if (hasMore) items.lastOrNull()?.usageId else null
}
