package com.heymoa.agentchat.presentation.api.dto

import com.heymoa.agentchat.application.dto.AgentChatHistoryResult
import com.heymoa.agentchat.application.dto.AgentChatMessageResult
import com.heymoa.agentchat.application.dto.PendingApproval
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ApprovalCard
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.ScopeRefKind
import com.heymoa.agentchat.domain.TurnFailureCode
import java.time.Instant

data class AgentChatMessagesResponse(
    val messages: List<AgentChatMessageResponse>,
    /** 지금 도는 턴. null 이면 아무것도 돌지 않습니다. */
    val activeTurn: AgentChatTurnResponse?,
    /** 확정 여부와 무관한 마지막 턴. 도는 턴이 있으면 [activeTurn] 과 같은 행입니다. */
    val lastTurn: AgentChatTurnResponse?,
    /** 도는 턴의 스트림에 `after=` 로 그대로 넣는 재생 시작점. 도는 턴이 없으면 null(처음부터). 불투명 문자열이라 크기 비교를 하지 않습니다. */
    val cursor: String?,
) {
    companion object {
        fun from(result: AgentChatHistoryResult): AgentChatMessagesResponse = AgentChatMessagesResponse(
            messages = result.messages.map(AgentChatMessageResponse::from),
            activeTurn = result.activeTurn?.let { AgentChatTurnResponse.from(it, result.pendingApproval) },
            lastTurn = result.lastTurn?.let { AgentChatTurnResponse.from(it) },
            cursor = result.cursor,
        )
    }
}

data class AgentChatTurnResponse(
    val turnId: String,
    val status: AgentChatTurnStatus,
    /** `FAILED` 일 때만 있습니다. */
    val failureCode: TurnFailureCode?,
    val retryable: Boolean,
    /** `status` 가 `WAITING_APPROVAL` 일 때만 있습니다. */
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
    val turnId: String?,
    val role: AgentChatMessageRole,
    val content: String,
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

/** `unavailable` 이면 `title` 이 null 입니다. 지워졌는지 권한을 잃었는지는 가르지 않습니다(존재가 새지 않게). */
data class ScopeRefResponse(val kind: ScopeRefKind, val id: String, val title: String?, val unavailable: Boolean) {
    companion object {
        fun from(ref: ScopeRef): ScopeRefResponse =
            ScopeRefResponse(ref.kind, ref.id, ref.title, unavailable = ref.title == null)
    }
}

data class PendingApprovalResponse(
    val approvalId: String,
    val tool: String,
    val summary: String?,
    /** 서버가 해석하지 않은 JSON 문자열 그대로입니다. 인자 없는 도구와 옛 행은 null 입니다. */
    val args: String?,
    /** ai 가 안 보냈거나 계약 밖이었거나 옛 행이면 null 이고, 그때 카드는 요약만으로 묻습니다. */
    val card: ApprovalCardResponse?,
) {
    companion object {
        fun from(approval: PendingApproval): PendingApprovalResponse = PendingApprovalResponse(
            approval.approvalId,
            approval.tool,
            approval.summary,
            approval.args,
            approval.card?.let(ApprovalCardResponse::from),
        )
    }
}

data class ApprovalCardResponse(
    val title: String,
    val target: String?,
    val warning: String?,
    val fields: List<Field>,
    val body: Body?,
    val items: List<Item>?,
) {
    data class Field(
        val label: String,
        val value: String?,
        val before: String?,
        val after: String?,
        val added: List<String>?,
        val removed: List<String>?,
        val kept: List<String>?,
    ) {
        companion object {
            fun from(field: ApprovalCard.Field): Field =
                Field(field.label, field.value, field.before, field.after, field.added, field.removed, field.kept)
        }
    }

    data class Body(val label: String, val text: String)

    data class Item(val title: String, val target: String?, val fields: List<Field>)

    companion object {
        fun from(card: ApprovalCard): ApprovalCardResponse = ApprovalCardResponse(
            title = card.title,
            target = card.target,
            warning = card.warning,
            fields = card.fields.map(Field::from),
            body = card.body?.let { Body(it.label, it.text) },
            items = card.items?.map { Item(it.title, it.target, it.fields.map(Field::from)) },
        )
    }
}
