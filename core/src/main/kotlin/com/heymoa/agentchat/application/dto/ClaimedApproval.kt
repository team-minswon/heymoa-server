package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.NoteState
import com.heymoa.agentchat.domain.ScopeRef
import java.time.Instant

/**
 * 승인 게이트를 통과하고 claim 된 것. 질문과 범위는 승인 요청 본문이 아니라 그 턴의 `USER` 행에서
 * 다시 읽은 값이다.
 */
data class ClaimedApproval(
    val turnId: String,
    val workspaceId: String,
    val message: String,
    val scope: List<ScopeRef>,
    /** 턴을 만들 때 찍은 값 그대로입니다. 재개 때 다시 판정하지 않습니다. */
    val noteStates: List<NoteState>? = null,
    /** `USER` 행의 `created_at`, 곧 턴 시각입니다. */
    val requestedAt: Instant? = null,
)
