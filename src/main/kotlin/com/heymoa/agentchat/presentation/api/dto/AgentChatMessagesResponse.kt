package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.application.dto.AgentChatHistoryResult
import com.heymoa.agentchat.application.dto.AgentChatMessageResult
import com.heymoa.agentchat.application.dto.PendingApproval
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.TurnFailureCode
import java.time.Instant

data class AgentChatMessagesResponse(
    val messages: List<AgentChatMessageResponse>,
    /** 지금 도는 턴. 없으면 null 이고, 그것이 「아무것도 안 돌고 있다」는 뜻이다. */
    val activeTurn: AgentChatTurnResponse?,
    /**
     * 이 대화의 마지막 턴(확정 여부 무관). 화면이 「앞 답이 실패했다」 배너를 그리는 근거다.
     * 도는 턴이 있으면 [activeTurn]과 **같은 행**을 가리킨다 — 브라우저는 `turnId`로 겹쳐 읽는다.
     */
    val lastTurn: AgentChatTurnResponse?,
    /**
     * 스트림에 붙을 때 「여기까지는 이미 안다」로 쓴다. `GET /events?after=` 에 **그대로** 넣는다.
     *
     * **[activeTurn]이 있으면 그 턴의 시작 경계**이고, 없으면 굳은 마지막 프레임의 번호다.
     * 도는 턴의 답은 [messages]에 아직 없으므로(끝나야 저장된다) 굳은 마지막 번호를 주면
     * **이미 흘러간 토큰 뒤**를 가리켜 답의 앞부분이 재생에서 사라진다.
     *
     * **`null` 이 아니다.** 대화가 조용했으면 `0` 이고, 그것은 「처음부터 다시」가 아니라
     * **「받을 백로그가 없다」**는 뜻이다 — 번호가 1부터라 `after=0` 은 「전부 달라」이고
     * 빈 로그에 대해서는 아무것도 안 준다.
     */
    val cursor: Long,
) {
    companion object {
        fun from(result: AgentChatHistoryResult): AgentChatMessagesResponse = AgentChatMessagesResponse(
            messages = result.messages.map(AgentChatMessageResponse::from),
            // **카드는 `activeTurn` 안에 산다.** 형제로 두면 승인 대기 중 새로고침한 화면이
            // 카드를 못 찾고, 그러면 사용자가 중지할 때까지 그 턴이 잠긴다.
            activeTurn = result.activeTurn?.let { AgentChatTurnResponse.from(it, result.pendingApproval) },
            // `lastTurn` 에는 카드를 안 싣는다 — 이미 끝난 턴의 카드는 눌러도 404 다.
            lastTurn = result.lastTurn?.let { AgentChatTurnResponse.from(it) },
            cursor = result.cursor,
        )
    }
}

/**
 * 턴 하나의 겉모습.
 *
 * **[retryable]을 저장하지 않는다.** 정책이 바뀌면 옛 행의 배너도 같이 바뀌어야 한다 —
 * 배너가 알고 싶은 것은 언제나 「**지금** 다시 눌러도 되나」다. DB 에는 코드 이름만 남고
 * 이 값은 여기서 파생한다.
 */
data class AgentChatTurnResponse(
    val turnId: String,
    val status: AgentChatTurnStatus,
    /** `FAILED` 일 때만 있다. */
    val failureCode: TurnFailureCode?,
    val retryable: Boolean,
    /**
     * 돌아온 화면이 다시 그릴 승인 카드. **`status` 가 `WAITING_APPROVAL` 일 때만 있다.**
     *
     * **`expiresAt` 이 없다** — 만료를 안 두므로 「이 시각을 넘기면 눌러도 404」가 거짓이 되고,
     * 필드를 남기면 화면이 없는 시계를 그린다. 답 없는 대기를 끝내는 것은 「중지」다.
     */
    val pendingApproval: PendingApprovalResponse?,
) {
    companion object {
        fun from(turn: AgentChatTurn, pendingApproval: PendingApproval? = null): AgentChatTurnResponse =
            AgentChatTurnResponse(
                turnId = requireNotNull(turn.id),
                status = turn.status,
                failureCode = turn.failureCode,
                retryable = turn.failureCode?.retryable ?: false,
                pendingApproval = pendingApproval?.let(PendingApprovalResponse::from),
            )
    }
}

data class AgentChatMessageResponse(
    /** 이 행을 만든 턴. 화면이 히스토리와 스트림 백로그의 두 벌을 이 값으로 접는다. */
    val turnId: String?,
    val role: AgentChatMessageRole,
    val content: String,
    /** USER 행은 붙인 것, ASSISTANT 행은 본 것. 없으면 빈 배열이다. */
    val scope: List<ScopeRefResponse>,
    val toolEvent: ToolEventResponse?,
    val createdAt: Instant,
) {
    companion object {
        fun from(result: AgentChatMessageResult): AgentChatMessageResponse = AgentChatMessageResponse(
            turnId = result.turnId,
            role = result.role,
            content = result.content,
            scope = result.scope.map(ScopeRefResponse::from),
            toolEvent = result.toolEvent?.let(ToolEventResponse::from),
            createdAt = result.createdAt,
        )
    }
}

/**
 * 범위 한 조각.
 *
 * **`unavailable` 이 참이면 `title` 이 null 이다** — 지워졌거나 권한을 잃었다. 둘을 갈라
 * 말하지 않는다: 갈라 답하면 「거기 무언가 있었다」가 샌다. 화면도 같은 값으로 접는다.
 */
data class ScopeRefResponse(val kind: ScopeRefKind, val id: String, val title: String?, val unavailable: Boolean) {
    companion object {
        fun from(ref: ScopeRef): ScopeRefResponse =
            ScopeRefResponse(ref.kind, ref.id, ref.title, unavailable = ref.title == null)
    }
}

/**
 * 승인 카드 하나의 겉모습.
 *
 * [args]는 **서버가 해석하지 않은 값 그대로**다 — 도구마다 모양이 달라서, 안에 무엇이 들었든
 * 화면에서는 글자다. 인자 없는 도구와 옛 행은 null 이고 그때 카드는 요약만으로 묻는다.
 */
data class PendingApprovalResponse(val approvalId: String, val tool: String, val summary: String?, val args: String?) {
    companion object {
        fun from(approval: PendingApproval): PendingApprovalResponse =
            PendingApprovalResponse(approval.approvalId, approval.tool, approval.summary, approval.args)
    }
}
