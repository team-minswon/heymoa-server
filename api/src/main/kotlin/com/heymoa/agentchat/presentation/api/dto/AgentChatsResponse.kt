package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.application.dto.AgentChatListPage
import com.heymoa.agentchat.application.dto.AgentChatSummary
import com.heymoa.agentchat.application.dto.RunningTurn
import com.heymoa.agentchat.domain.AgentChatTitleSource
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import java.time.Instant

/**
 * [hasMore] 가 true 일 때만 [nextUpdatedAt]·[nextChatId] 에 값이 있고, 다음 요청이 `afterUpdatedAt`·`afterChatId` 로
 * 그대로 실어 보낸다.
 */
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

/**
 * 목록 한 줄.
 *
 * [title]은 절대 `null` 이 아니다 — 빈 값이면 `"새 대화"` 다.
 *
 * 열려 있는 대화의 상태는 스트림이 이긴다. 목록은 폴링 주기만큼 늦다 — 어긋나면 턴 id 로
 * 맞추고, 그 규칙을 화면이 진다.
 */
data class AgentChatSummaryResponse(
    val chatId: String,
    val title: String,
    /** 제목이 어디서 왔나. 표시용이 아니다(APP-1431). */
    val titleSource: AgentChatTitleSource,
    val updatedAt: Instant,
    /** 살아 있는 턴. 없으면 `null` 이고 그때 이 줄에는 배지가 안 붙는다. */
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

/**
 * 배지가 읽는 값. `activeTurn` 이 아니다 — 본문도 대기 중인 승인도 안 싣는다.
 *
 * `status` 에 오는 값은 둘뿐이다 — `IN_PROGRESS` 와 `WAITING_APPROVAL`. 확정된 턴은
 * 여기 안 들어온다.
 */
data class RunningTurnResponse(val turnId: String, val status: AgentChatTurnStatus) {
    companion object {
        fun from(turn: RunningTurn): RunningTurnResponse = RunningTurnResponse(turn.turnId, turn.status)
    }
}
