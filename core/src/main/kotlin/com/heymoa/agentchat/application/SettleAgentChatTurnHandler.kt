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

/**
 * 정산 — 스트림을 한 번 읽어 행을 만들고 턴을 굳힌다. 부르는 곳이 셋(리더·중지·워치독)이고
 * 두 인스턴스가 같은 순간 불러도 조건부 UPDATE 가 한 쪽만 통과시킨다. 진 쪽은 행을 하나도 안 쓴다.
 *
 * Redis 예외는 그대로 올린다. 부르는 쪽이 자기 실패 모드로 접는다.
 */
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
    private val titleRequests: RequestAgentChatTitleHandler,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 스트림 꼬리 대신 상태를 정해 준다. 중지와 워치독 타임아웃이 쓴다. */
    data class TimeoutGuard(val updatedAt: Instant, val heartbeatToken: String?)

    sealed interface Forced {
        data object Cancelled : Forced

        data class Failed(val code: TurnFailureCode, val timeoutGuard: TimeoutGuard? = null) : Forced
    }

    /**
     * 실제로 굳혔으면 true. 아직 도는 턴이거나 남이 먼저 굳혔으면 false.
     *
     * 스트림은 트랜잭션 밖에서 읽는다. Redis 왕복이 커넥션을 쥔 채 돌면 풀이 SSE 펌프 수만큼 잠긴다.
     */
    fun settle(chatId: String, turnId: String, settler: Settler, forced: Forced? = null): Boolean {
        val frames = reader.readAll(turnId)
        return requireNotNull(transactionTemplate.execute { tx -> settle(tx, chatId, turnId, frames, forced, settler) })
    }

    /**
     * 스트림에 닿지 않을 때(Valkey 다운). 행 없이 상태만 굳히고 종료 프레임도 안 쓴다 — 부분 답은 잃는다.
     * 리더는 재접속으로 DB 상태를 받는다.
     */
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
        // 꼬리만 먼저 읽어 상태를 정한다. 진 쪽은 나머지 프레임을 읽지도 않는다.
        val tail = frames.lastOrNull()?.let(parser::parse)
        val outcome = TurnFrames.outcomeOf(tail, forced) ?: return false
        // 꼬리 카드가 이미 선 승인이면 재개가 다시 연 턴이다. ai 가 첫 프레임을 쓰기 전이라 굳힐 것이 없다.
        if (outcome.status == AgentChatTurnStatus.WAITING_APPROVAL && toolApprovals.isStanding(tail)) return false

        // 대화 → 턴 순서로 잡는다. 대화가 지워졌으면 굳힐 것도 쓸 곳도 없다(APP-1409) — 대화 삭제의 CASCADE 와 순서가 엇갈리면
        // 턴을 쥔 정산과 대화를 쥔 삭제가 서로 물린다.
        if (!agentChatRepository.lockForKeyShare(chatId)) return false

        // UPDATE 가 먼저다. 0행이면 남이 먼저 굳혔다 — 행을 하나도 안 쓴다.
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
            // 승인 등록에 실패했다. 카드를 안 세우므로 UPDATE 도 되돌린다 — 턴은 IN_PROGRESS 로 남는다.
            tx.setRollbackOnly()
            return false
        }
        // 처음 정상 완료된 턴이면 AI 제목을 한 번 요청한다(APP-1431). 표식과 아웃박스가 이 정산과 함께 커밋된다
        if (outcome.status == AgentChatTurnStatus.COMPLETED) {
            titleRequests.requestOnce(chatId, turnId, agentChatRepository.findById(chatId)?.workspaceId, now)
        }
        // 펌프·중지·워치독 셋이 모두 여기를 지난다 — 종결·취소·오래된 턴 정리·승인 대기 전이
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
        // 커밋에 실패하면 턴은 미정산으로 남고 다시 정산된다. 그때 한 번만 센다
        val label = outcome.metricLabel()
        // 강제로 굳힌 턴은 종료 프레임이 없다 — 정산 시각이 종결이다. 종료 프레임이 꼬리면 그 시각이다.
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

    /** 맵은 전체에서, 행은 구간에서. 승인 등록이 실패한 `WAITING_APPROVAL` 이면 false. */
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
        // 대화 행의 사람 이름은 그 워크스페이스에서 보이는 이름이다(APP-1204)
        val requesterName by lazy { memberNames.requireName(chat.workspaceId, requesterId) }
        val answer = TurnFrames.answerOf(outcome, segment)
        val rows = turnRows.of(chatId, segment, context, answer, outcome.refs) { requesterName }

        if (outcome.status == AgentChatTurnStatus.WAITING_APPROVAL) {
            // 구간의 꼬리가 그 카드다 — `segmentOf` 가 카드를 경계로 자른다.
            val card = segment.last() as AgentChatEvent.ApprovalRequest
            // 등록하지 못한 까닭은 [ToolApprovals.register] 가 남긴다.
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

    /** 롤백된 정산이 프레임을 남기면 안 된다. 쓰기 실패는 warn 만 — DB 가 정본이고 리더는 재접속으로 닫힌다. */
    private fun appendAfterCommit(turnId: String, name: String, data: String) = afterCommit {
        runCatching { writer.append(turnId, name, data) }
            .onFailure {
                log.warn("종료 프레임 기록 실패: turnId={}, event={}, exception={}", turnId, name, it.javaClass.simpleName)
            }
    }
}
