package com.heymoa.agentdelegation.domain

import java.time.Instant

/**
 * 외부 에이전트 요청 하나의 흔적. 본문은 없다 — 무엇을 물었고 무엇을 받았는지는 남기지 않고, 어느 도구를
 * 몇 건 돌려줬는지만 남긴다.
 *
 * 쓰고 나면 바뀌지 않는다. 시각은 상한 판정과 같은 시계([occurredAt])로 찍는다. 순수 도메인 모델이다 — JPA 를 모른다.
 * 매핑은 영속 모듈의 `AgentDelegationUsageEntity` 가 한다(APP-999). [id] 는 저장 전에는 null 이다.
 */
class AgentDelegationUsage(
    val delegationId: String,
    /** 도구 호출이 아니면(연결 확인·도구 목록) null 이다. */
    val toolName: String?,
    val outcome: AgentDelegationUsageOutcome,
    val resultCount: Int?,
    val durationMs: Long,
    val occurredAt: Instant,
    val id: String? = null,
)

enum class AgentDelegationUsageOutcome { SUCCEEDED, FAILED }
