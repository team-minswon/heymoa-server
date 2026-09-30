package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.dto.AgentChatEventNames
import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.application.dto.TurnRow
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.AgentChatMetrics
import com.heymoa.agentchat.infra.redis.AgentChatStreamReader
import com.heymoa.agentchat.infra.redis.AgentChatStreamWriter
import com.heymoa.common.infra.Traffic
import com.heymoa.common.infra.persistence.afterCommit
import com.heymoa.user.application.UserNameHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.TransactionStatus
import org.springframework.transaction.support.TransactionTemplate
import tools.jackson.databind.ObjectMapper
import java.time.Clock
import java.time.Duration

/**
 * 정산 — 스트림을 한 번 읽어 행을 만들고 턴을 굳힌다. 부르는 곳이 셋(리더·중지·워치독)이고
 * 두 인스턴스가 같은 순간 불러도 조건부 UPDATE 가 한 쪽만 통과시킨다. 진 쪽은 행을 하나도 안 쓴다.
 *
 * Redis 예외는 그대로 올린다. 부르는 쪽이 자기 실패 모드로 접는다.
 */
@Component
class SettleAgentChatTurnHandler(
    private val reader: AgentChatStreamReader,
    private val writer: AgentChatStreamWriter,
    private val turnRepository: AgentChatTurnRepository,
    private val agentChatRepository: AgentChatRepository,
    private val userNameHandler: UserNameHandler,
    private val parser: AgentChatEventParser,
    private val turnRows: TurnRows,
    private val toolApprovals: ToolApprovals,
    private val appendAgentChatMessageHandler: AppendAgentChatMessageHandler,
    private val metrics: AgentChatMetrics,
    private val objectMapper: ObjectMapper,
    private val clock: Clock,
    private val transactionTemplate: TransactionTemplate,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 스트림 꼬리 대신 상태를 정해 준다. 중지와 워치독 타임아웃이 쓴다. */
    sealed interface Forced {
        data object Cancelled : Forced

        data class Failed(val code: TurnFailureCode) : Forced
    }

    /**
     * 실제로 굳혔으면 true. 아직 도는 턴이거나 남이 먼저 굳혔으면 false.
     *
     * 스트림은 트랜잭션 밖에서 읽는다. Redis 왕복이 커넥션을 쥔 채 돌면 풀이 SSE 펌프 수만큼 잠긴다.
     */
    fun settle(chatId: String, turnId: String, forced: Forced? = null): Boolean {
        val frames = reader.readAll(turnId)
        return requireNotNull(transactionTemplate.execute { tx -> settle(tx, chatId, turnId, frames, forced) })
    }

    /**
     * 스트림에 닿지 않을 때(Valkey 다운). 행 없이 상태만 굳히고 종료 프레임도 안 쓴다 — 부분 답은 잃는다.
     * 리더는 재접속으로 DB 상태를 받는다.
     */
    fun settleUnread(chatId: String, turnId: String, forced: Forced): Boolean = requireNotNull(
        transactionTemplate.execute { tx ->
            settle(tx, chatId, turnId, emptyList(), forced, writeTerminalFrame = false)
        },
    )

    private fun settle(
        tx: TransactionStatus,
        chatId: String,
        turnId: String,
        frames: List<StreamFrame>,
        forced: Forced?,
        writeTerminalFrame: Boolean = true,
    ): Boolean {
        // 꼬리만 먼저 읽어 상태를 정한다. 진 쪽은 나머지 프레임을 읽지도 않는다.
        val tail = frames.lastOrNull()?.let(parser::parse)
        val outcome = TurnFrames.outcomeOf(tail, forced) ?: return false

        // UPDATE 가 먼저다. 0행이면 남이 먼저 굳혔다 — 행을 하나도 안 쓴다.
        val now = clock.instant()
        if (!turnRepository.settle(turnId, outcome.status, outcome.code, now)) return false

        val events = parser.parse(frames.dropLast(1)) + listOfNotNull(tail)
        val traffic = metrics.trafficOf { agentChatRepository.findById(chatId)?.workspaceId }
        if (!writeRows(chatId, turnId, events, outcome, traffic)) {
            // 승인 등록에 실패했다. 카드를 안 세우므로 UPDATE 도 되돌린다 — 턴은 IN_PROGRESS 로 남는다.
            tx.setRollbackOnly()
            return false
        }
        if (writeTerminalFrame) {
            terminalFrameOf(turnId, outcome)?.let { (name, data) -> appendAfterCommit(turnId, name, data) }
        }

        val turn = turnRepository.findById(turnId)
        val elapsed = turn?.let { Duration.between(it.createdAt, now) } ?: Duration.ZERO
        val startDelay = turn?.let { TurnFrames.startDelayOf(frames, it.createdAt) }
        // 커밋에 실패하면 턴은 미정산으로 남고 다시 정산된다. 그때 한 번만 센다
        afterCommit {
            metrics.relayFinished(metricOutcomeOf(outcome), elapsed, traffic)
            startDelay?.let { metrics.turnStarted(it, traffic) }
        }
        log.info(
            "agent 채팅 턴을 굳혔습니다: chatId={}, turnId={}, status={}, code={}, frameCount={}, durationMs={}",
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
        val requesterId by lazy {
            requireNotNull(agentChatRepository.findById(chatId)) { "대화가 없습니다: $chatId" }.userId
        }
        val requesterName by lazy { userNameHandler.requireName(requesterId) }
        val answer = when (outcome.status) {
            AgentChatTurnStatus.COMPLETED -> outcome.content
            AgentChatTurnStatus.CANCELLED, AgentChatTurnStatus.FAILED -> TurnFrames.partialAnswerOf(segment)
            else -> null
        }
        val rows = turnRows.of(chatId, segment, context, answer, outcome.refs) { requesterName }

        if (outcome.status == AgentChatTurnStatus.WAITING_APPROVAL) {
            // 구간의 꼬리가 그 카드다 — `segmentOf` 가 카드를 경계로 자른다.
            val card = segment.last() as AgentChatEvent.ApprovalRequest
            if (toolApprovals.register(chatId, turnId, requesterId, card, context) == null) {
                log.warn("승인 등록에 실패해 카드를 안 세웁니다: chatId={}, turnId={}", chatId, turnId)
                return false
            }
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

    private fun terminalFrameOf(turnId: String, outcome: TurnOutcome): Pair<String, String>? = when (outcome.status) {
        AgentChatTurnStatus.FAILED -> {
            val failure = requireNotNull(outcome.code)
            AgentChatEventNames.TURN_FAILED to objectMapper.writeValueAsString(
                mapOf("turnId" to turnId, "code" to failure.name, "retryable" to failure.retryable),
            )
        }

        AgentChatTurnStatus.CANCELLED ->
            AgentChatEventNames.TURN_CANCELLED to objectMapper.writeValueAsString(mapOf("turnId" to turnId))

        else -> null
    }

    /** 롤백된 정산이 프레임을 남기면 안 된다. 쓰기 실패는 warn 만 — DB 가 정본이고 리더는 재접속으로 닫힌다. */
    private fun appendAfterCommit(turnId: String, name: String, data: String) = afterCommit {
        runCatching { writer.append(turnId, name, data) }
            .onFailure {
                log.warn("종료 프레임을 못 썼습니다: turnId={}, event={}, reason={}", turnId, name, it.javaClass.simpleName)
            }
    }

    private fun metricOutcomeOf(outcome: TurnOutcome): String = when (outcome.status) {
        AgentChatTurnStatus.COMPLETED -> AgentChatMetrics.OUTCOME_COMPLETED

        AgentChatTurnStatus.WAITING_APPROVAL -> AgentChatMetrics.OUTCOME_WAITING_APPROVAL

        AgentChatTurnStatus.CANCELLED -> AgentChatMetrics.OUTCOME_CANCELLED

        AgentChatTurnStatus.FAILED ->
            if (outcome.code == TurnFailureCode.UPSTREAM_ERROR) {
                AgentChatMetrics.OUTCOME_UPSTREAM_ERROR
            } else {
                AgentChatMetrics.OUTCOME_FAILED
            }

        AgentChatTurnStatus.IN_PROGRESS -> AgentChatMetrics.OUTCOME_FAILED
    }
}
