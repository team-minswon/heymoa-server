package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.application.dto.TurnRow
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.shared.application.Traffic
import com.heymoa.shared.application.UserEventHints
import com.heymoa.shared.application.afterCommit
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.workspace.application.WorkspaceMemberNameHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Duration
import java.time.Instant

@Component
class SettleAgentChatTurnHandler(
    private val reader: AgentChatStreamReadPort,
    private val writer: AgentChatStreamWritePort,
    private val turnRepository: AgentChatTurnRepository,
    private val agentChatRepository: AgentChatRepository,
    private val memberNames: WorkspaceMemberNameHandler,
    private val parser: AgentChatEventParser,
    private val turnRows: TurnRows,
    private val toolApprovals: ToolApprovals,
    private val appendAgentChatMessageHandler: AppendAgentChatMessageHandler,
    private val metrics: AgentChatMetrics,
    private val turnMetrics: AgentChatTurnMetrics,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
    private val transactionTemplate: TransactionTemplate,
    private val hints: UserEventHints,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    data class TimeoutGuard(val updatedAt: Instant, val heartbeatToken: String?)

    sealed interface Forced {
        data object Cancelled : Forced

        data class Failed(val code: TurnFailureCode, val timeoutGuard: TimeoutGuard? = null) : Forced
    }

    fun settle(chatId: String, turnId: String, settler: Settler, forced: Forced? = null): Boolean {
        val frames = reader.readAll(turnId)
        return requireNotNull(transactionTemplate.execute { tx -> settle(tx, chatId, turnId, frames, forced, settler) })
    }

    fun settleUnread(chatId: String, turnId: String, settler: Settler, forced: Forced): Boolean = requireNotNull(
        transactionTemplate.execute { tx ->
            settle(tx, chatId, turnId, emptyList(), forced, settler, writeTerminalFrame = false)
        },
    )

    private fun settle(
        tx: TransactionStatus,
        chatId: String,
        turnId: String,
        frames: List<StreamFrame>,
        forced: Forced?,
        settler: Settler,
        writeTerminalFrame: Boolean = true,
    ): Boolean {
        val tail = frames.lastOrNull()?.let(parser::parse)
        val outcome = TurnFrames.outcomeOf(tail, forced) ?: return false
        if (outcome.status == AgentChatTurnStatus.WAITING_APPROVAL && toolApprovals.isStanding(tail)) return false

        if (!agentChatRepository.lockForKeyShare(chatId)) return false

        val now = clock.instant()
        val guard = (forced as? Forced.Failed)?.timeoutGuard
        val settled = if (guard != null) {
            turnRepository.settleTimeoutIfCurrent(turnId, guard.updatedAt, guard.heartbeatToken, now)
        } else {
            turnRepository.settle(turnId, outcome.status, outcome.code, now)
        }
        if (!settled) return false

        val events = parser.parse(frames.dropLast(1)) + listOfNotNull(tail)
        val traffic = metrics.trafficOf { agentChatRepository.findById(chatId)?.workspaceId }
        if (!writeRows(chatId, turnId, events, outcome, traffic)) {
            tx.setRollbackOnly()
            return false
        }
        agentChatRepository.findById(chatId)?.let {
            hints.publishAfterCommit(UserEventHint.ChatsChanged(it.userId, it.workspaceId))
        }
        if (writeTerminalFrame) {
            TurnFrames.terminalFrameOf(turnId, outcome, objectMapper)?.let { (name, data) ->
                appendAfterCommit(turnId, name, data)
            }
        }

        val turn = turnRepository.findById(turnId)
        val elapsed = turn?.let { Duration.between(it.createdAt, now) } ?: Duration.ZERO
        val startDelay = turn?.let { TurnFrames.startDelayOf(frames, it.createdAt) }
        val label = outcome.metricLabel()
        val terminalAt =
            tail?.takeIf { forced == null && (it is AgentChatEvent.MessageEnd || it is AgentChatEvent.Error) }
                ?.at ?: now
        val timings = TurnObservation.of(events)
        afterCommit {
            metrics.relayFinished(label, elapsed, traffic, outcome.code, settler)
            startDelay?.let { metrics.turnStarted(it, traffic) }
            turn?.let { turnMetrics.contentObserved(label, outcome.status, traffic, it.createdAt, timings, terminalAt) }
        }
        log.info(
            "agent 채팅 턴 정산 완료: chatId={}, turnId={}, status={}, code={}, frameCount={}, elapsedMs={}",
            chatId,
            turnId,
            outcome.status,
            outcome.code,
            frames.size,
            elapsed.toMillis(),
        )
        return true
    }

    private fun writeRows(
        chatId: String,
        turnId: String,
        events: List<AgentChatEvent>,
        outcome: TurnOutcome,
        traffic: Traffic,
    ): Boolean {
        val segment = TurnFrames.segmentOf(events, outcome.status)
        val context = turnRows.contextOf(chatId, events, segment)
        val chat by lazy { requireNotNull(agentChatRepository.findById(chatId)) { "대화가 없습니다: $chatId" } }
        val requesterId by lazy { chat.userId }
        val requesterName by lazy { memberNames.requireName(chat.workspaceId, requesterId) }
        val answer = TurnFrames.answerOf(outcome, segment)
        val rows = turnRows.of(chatId, segment, context, answer, outcome.refs) { requesterName }

        if (outcome.status == AgentChatTurnStatus.WAITING_APPROVAL) {
            val card = segment.last() as AgentChatEvent.ApprovalRequest
            if (toolApprovals.register(chatId, turnId, requesterId, card, context) == null) return false
        }
        toolApprovals.resolve(rows, traffic)

        rows.forEach { row ->
            when (row) {
                is TurnRow.Thinking -> appendAgentChatMessageHandler.appendThinking(chatId, turnId, row.content)

                is TurnRow.Tool -> appendAgentChatMessageHandler.appendTool(chatId, turnId, row)

                is TurnRow.Assistant ->
                    appendAgentChatMessageHandler.appendAssistant(chatId, turnId, row.content, row.refs)
            }
        }
        return true
    }

    private fun appendAfterCommit(turnId: String, name: String, data: String) = afterCommit {
        runCatching { writer.append(turnId, name, data) }
            .onFailure {
                log.warn("종료 프레임 기록 실패: turnId={}, event={}, exception={}", turnId, name, it.javaClass.simpleName)
            }
    }
}
