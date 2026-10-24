package com.heymoa.agentchat.infra.persistence

import com.heymoa.agentchat.domain.AgentChatTitleSource
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.querydsl.core.annotations.QueryProjection
import java.time.Instant

/**
 * 목록 조회가 대화 행에서 뽑는 것. `@QueryProjection` 을 쓰는 이유는 raw `Tuple` 이면
 * select 목록과 꺼내는 자리가 따로 바뀔 수 있어서다 — 필드를 빼먹어도 컴파일이 되고
 * 런타임에야 터진다.
 */
data class AgentChatRow @QueryProjection constructor(
    val chatId: String,
    val title: String,
    val titleSource: AgentChatTitleSource,
    val updatedAt: Instant,
)

/** 살아 있는 턴 한 줄. 같은 이유로 Q DTO 다. */
data class RunningTurnRow @QueryProjection constructor(
    val chatId: String,
    val turnId: String,
    val status: AgentChatTurnStatus,
)
