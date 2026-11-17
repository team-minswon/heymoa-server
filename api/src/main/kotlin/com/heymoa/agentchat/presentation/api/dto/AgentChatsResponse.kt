package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.application.dto.AgentChatListPage
import com.heymoa.agentchat.application.dto.AgentChatSummary
import com.heymoa.agentchat.application.dto.RunningTurn
import com.heymoa.agentchat.domain.AgentChatTitleSource
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import java.time.Instant

/** [hasMore] 일 때만 [nextUpdatedAt]·[nextChatId] 가 있고, 다음 요청이 `afterUpdatedAt`·`afterChatId` 로 그대로 보냅니다. */
data class AgentChatsResponse(
    val chats: List<AgentChatSummaryResponse>,
    val hasMore: Boolean,
    val nextUpdatedAt: Instant?,
    val nextChatId: String?,
) {
    companion object {
        fun from(page: AgentChatListPage): AgentChatsResponse = AgentChatsResponse(
            page.chats.map(AgentChatSummaryResponse::from),
            page.hasMore,
            page.nextCursor?.updatedAt,
            page.nextCursor?.chatId,
        )
    }
}

data class AgentChatSummaryResponse(
    val chatId: String,
    val title: String,
    val titleSource: AgentChatTitleSource,
    val updatedAt: Instant,
    val runningTurn: RunningTurnResponse?,
) {
    companion object {
        fun from(summary: AgentChatSummary): AgentChatSummaryResponse = AgentChatSummaryResponse(
            chatId = summary.chatId,
            title = summary.title,
            titleSource = summary.titleSource,
            updatedAt = summary.updatedAt,
            runningTurn = summary.runningTurn?.let(RunningTurnResponse::from),
        )
    }
}

/** `status` 는 `IN_PROGRESS`·`WAITING_APPROVAL` 둘뿐입니다. */
data class RunningTurnResponse(val turnId: String, val status: AgentChatTurnStatus) {
    companion object {
        fun from(turn: RunningTurn): RunningTurnResponse = RunningTurnResponse(turn.turnId, turn.status)
    }
}
