package com.heymoa.agentchat.application.dto

import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.ScopeRef
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

data class AgentChatMessageProjection @QueryProjection constructor(
    /**
     * 이 행을 만든 턴. **화면이 두 벌을 접는 열쇠다.**
     *
     * 진행 중인 턴의 `TOOL`·`THINKING` 행은 히스토리와 스트림 백로그 **양쪽에서** 온다.
     * 이 값이 없으면 같은 도구 카드가 두 개 그려지고, `toolEvent` 에 `toolCallId` 가 없어
     * 대신 쓸 열쇠도 없다.
     *
     * 턴이 지워지면 `SET NULL` 이라 nullable 이다.
     */
    val turnId: String?,
    val role: AgentChatMessageRole,
    val content: String,
    /** USER 행이 그때 **붙인** 것. 죽은 id 가 섞여 있을 수 있어 읽을 때 재검증한다. */
    val scope: List<ScopeRef>?,
    /** ASSISTANT 행이 **실제로 본** 것. 같은 이유로 재검증한다. */
    val refs: List<ScopeRef>?,
    val toolName: String?,
    val toolDecision: String?,
    val toolStatus: String?,
    val toolUrl: String?,
    val createdAt: Instant,
)
