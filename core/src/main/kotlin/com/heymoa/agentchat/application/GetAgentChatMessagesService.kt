package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatHistoryResult
import com.heymoa.agentchat.application.dto.AgentChatMessageResult
import com.heymoa.agentchat.application.dto.PendingApproval
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.application.dto.ToolEventResult
import com.heymoa.agentchat.application.dto.TurnRow
import com.heymoa.agentchat.domain.AgentChatMessageRole
import com.heymoa.agentchat.domain.AgentChatTurn
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.workspace.application.WorkspaceMemberNameHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.transaction.annotation.Isolation
import org.springframework.transaction.annotation.Transactional
import java.time.Instant

@Service
class GetAgentChatMessagesService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val agentChatMessageQueryDao: AgentChatMessageQueryDao,
    private val scopeRefResolver: ScopeRefResolver,
    private val reader: AgentChatStreamReadPort,
    private val toolApprovalRepository: ToolApprovalRepository,
    private val parser: AgentChatEventParser,
    private val turnRows: TurnRows,
    private val memberNames: WorkspaceMemberNameHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    // 메시지와 마지막 턴을 두 문장으로 읽습니다. READ_COMMITTED 면 그 사이 정산이 커밋돼 「COMPLETED 인데 답이 없다」가 나갑니다.
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    operator fun invoke(userId: String, chatId: String): AgentChatHistoryResult {
        val chat = agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
        val messages = agentChatMessageQueryDao.findByChatId(chatId)
        val lastTurn = turnRepository.findLatestByChatId(chatId)
        val activeTurn = lastTurn?.takeUnless { it.status.terminal }
        val live = activeTurn?.let { liveOf(chatId, chat.workspaceId, chat.userId, it) } ?: Live.NONE
        val resolved = scopeRefResolver.resolveAll(
            chat.workspaceId,
            messages.map { it.scope ?: it.refs } + live.rows.map { it.scope },
        )
        return AgentChatHistoryResult(
            messages = messages.mapIndexed { i, projection -> AgentChatMessageResult.from(projection, resolved[i]) } +
                live.rows.mapIndexed { i, row -> row.copy(scope = resolved[messages.size + i].orEmpty()) },
            activeTurn = activeTurn,
            lastTurn = lastTurn,
            cursor = live.cursor,
            pendingApproval = activeTurn
                ?.takeIf { it.status == AgentChatTurnStatus.WAITING_APPROVAL }
                ?.let { toolApprovalRepository.findPendingByTurnId(requireNotNull(it.id)) }
                ?.let { PendingApproval(it.id, it.tool, it.summary, it.args, it.card) },
        )
    }

    private data class Live(val rows: List<AgentChatMessageResult>, val cursor: String?) {
        companion object {
            val NONE = Live(emptyList(), null)
        }
    }

    private fun liveOf(chatId: String, workspaceId: String, ownerId: String, turn: AgentChatTurn): Live = runCatching {
        val turnId = requireNotNull(turn.id)
        val frames = reader.readAll(turnId)
        when (val plan = TurnFrames.planLive(turn.status, frames)) {
            LivePlan.None -> Live.NONE
            is LivePlan.CardOnly -> Live(emptyList(), plan.cursor)
            is LivePlan.Rebuild -> Live(rowsOf(chatId, workspaceId, ownerId, turnId, frames), plan.cursor)
        }
    }.getOrElse {
        log.warn("턴 스트림 읽기 실패: turnId={}, exception={}", turn.id, it.javaClass.simpleName)
        Live.NONE
    }

    private fun rowsOf(
        chatId: String,
        workspaceId: String,
        ownerId: String,
        turnId: String,
        frames: List<StreamFrame>,
    ): List<AgentChatMessageResult> {
        val events = parser.parse(frames)
        val segment = TurnFrames.segmentOf(events, AgentChatTurnStatus.IN_PROGRESS)
        val context = turnRows.contextOf(chatId, events, segment)
        val answer = TurnFrames.partialAnswerOf(segment)
        return turnRows.of(chatId, segment, context, answer) { memberNames.requireName(workspaceId, ownerId) }
            .map { it.toResult(turnId) }
    }

    private fun TurnRow.toResult(turnId: String): AgentChatMessageResult = when (this) {
        is TurnRow.Thinking -> result(turnId, AgentChatMessageRole.THINKING, content, at)

        is TurnRow.Tool -> result(
            turnId,
            AgentChatMessageRole.TOOL,
            content,
            at,
            refs.orEmpty(),
            ToolEventResult(tool, decision, status, url, card),
        )

        is TurnRow.Assistant -> result(turnId, AgentChatMessageRole.ASSISTANT, content, at, refs)
    }

    private fun result(
        turnId: String,
        role: AgentChatMessageRole,
        content: String,
        at: Instant,
        scope: List<ScopeRef> = emptyList(),
        toolEvent: ToolEventResult? = null,
    ) = AgentChatMessageResult(turnId, role, content, scope, toolEvent, at)
}
