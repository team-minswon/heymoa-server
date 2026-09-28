package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.ScopeRef

/**
 * 승인 게이트를 통과하고 claim 된 것. 질문과 범위는 승인 요청 본문이 아니라 그 턴의 `USER` 행에서
 * 다시 읽은 값이다.
 */
data class ClaimedApproval(val turnId: String, val workspaceId: String, val message: String, val scope: List<ScopeRef>)
