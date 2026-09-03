package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.StreamFrame
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.AgentChatMetrics
import com.heymoa.agentchat.infra.redis.AgentChatStreamReader
import com.heymoa.agentchat.infra.redis.AgentChatStreamWriter
import com.heymoa.user.application.UserNameHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Transactional
import org.springframework.transaction.interceptor.TransactionAspectSupport
import org.springframework.transaction.support.TransactionSynchronization
import org.springframework.transaction.support.TransactionSynchronizationManager
import java.time.Clock
import java.time.Duration

/**
 * 정산 — 스트림을 한 번 읽어 행을 만들고 턴을 굳힌다. 부르는 곳이 셋(리더·중지·워치독)이고
 * 두 인스턴스가 같은 순간 불러도 **조건부 UPDATE 가 한 쪽만 통과시킨다.** 진 쪽은 행을 하나도 안 쓴다.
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
    private val toolApprovalEventHandler: ToolApprovalEventHandler,
    private val appendAgentChatMessageHandler: AppendAgentChatMessageHandler,
    private val payloads: AgentChatEventPayloads,
    private val metrics: AgentChatMetrics,
    private val clock: Clock,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /** 스트림 꼬리 대신 상태를 정해 준다. 중지와 워치독 타임아웃이 쓴다. */
    sealed interface Forced {
        data object Cancelled : Forced

        data class Failed(val code: TurnFailureCode) : Forced
    }

    /** 실제로 굳혔으면 true. 아직 도는 턴이거나 남이 먼저 굳혔으면 false. */
    @Transactional
    fun settle(chatId: String, turnId: String, forced: Forced? = null): Boolean {
        val frames = reader.readAll(turnId)
        val tail = frames.lastOrNull()
        var status = when (forced) {
            null -> tail?.let(TurnFrames::terminalStatusOf) ?: return false
            Forced.Cancelled -> AgentChatTurnStatus.CANCELLED
            is Forced.Failed -> AgentChatTurnStatus.FAILED
        }
        var code = (forced as? Forced.Failed)?.code
        var content: String? = null
        var refs: List<ScopeRef> = emptyList()
        when (status) {
            AgentChatTurnStatus.COMPLETED -> {
                content = payloads.content(requireNotNull(tail).data)
                // 계약상 content 는 비어 있지 않은 문자열이다. 아니면 답 없는 완료가 되므로 실패로 접는다.
                if (content == null) {
                    status = AgentChatTurnStatus.FAILED
                    code = TurnFailureCode.UPSTREAM_ERROR
                } else {
                    refs = payloads.refs(tail.data)
                }
            }

            AgentChatTurnStatus.FAILED -> code = code ?: TurnFailureCode.UPSTREAM_ERROR

            else -> Unit
        }

        // UPDATE 가 먼저다. 0행이면 남이 먼저 굳혔다 — 행을 하나도 안 쓴다.
        val now = clock.instant()
        if (!turnRepository.settle(turnId, status, code, now)) return false

        val segment = TurnFrames.segmentOf(frames, status)
        if (!writeRows(chatId, turnId, frames, segment, status, content, refs)) {
            // 승인 등록에 실패했다. 카드를 안 세우므로 UPDATE 도 되돌린다 — 턴은 IN_PROGRESS 로 남는다.
            TransactionAspectSupport.currentTransactionStatus().setRollbackOnly()
            return false
        }
        terminalFrameOf(turnId, status, code)?.let { (name, data) -> appendAfterCommit(turnId, name, data) }

        val elapsed = turnRepository.findById(turnId)?.let { Duration.between(it.createdAt, now) } ?: Duration.ZERO
        metrics.relayFinished(outcomeOf(status, code), elapsed)
        log.info(
            "agent 채팅 턴을 굳혔습니다: chatId={}, turnId={}, status={}, code={}, frameCount={}, durationMs={}",
            chatId,
            turnId,
            status,
            code,
            frames.size,
            elapsed.toMillis(),
        )
        return true
    }

    /** 맵은 전체에서, 행은 구간에서. 승인 등록이 실패한 `WAITING_APPROVAL` 이면 false. */
    private fun writeRows(
        chatId: String,
        turnId: String,
        frames: List<StreamFrame>,
        segment: List<StreamFrame>,
        status: AgentChatTurnStatus,
        content: String?,
        refs: List<ScopeRef>,
    ): Boolean {
        val toolCallIdToTool = mutableMapOf<String, String>()
        val toolCallIdToArgs = mutableMapOf<String, String>()
        val toolCallIdToLabel = mutableMapOf<String, String>()
        val toolCallIdToTarget = mutableMapOf<String, ScopeRef>()
        frames.filter { it.name in ToolApprovalEventHandler.TOOL_CALL_ID_SOURCE_EVENTS }.forEach { frame ->
            toolApprovalEventHandler.extractToolCallId(frame.name, frame.data)?.let { (id, tool) ->
                toolCallIdToTool[id] =
                    tool
            }
            toolApprovalEventHandler.extractArgs(frame.name, frame.data)?.let { (id, args) ->
                toolCallIdToArgs[id] =
                    args
            }
            toolApprovalEventHandler.extractLabel(frame.name, frame.data)?.let { (id, label) ->
                toolCallIdToLabel[id] =
                    label
            }
            toolApprovalEventHandler.extractTarget(frame.name, frame.data)?.let { (id, target) ->
                toolCallIdToTarget[id] =
                    target
            }
        }
        // 재개 구간에는 `tool_call_start` 가 안 온다. 결과의 도구 귀속은 그 구간을 연 카드의 도구다.
        val fallbackTool = frames.lastOrNull {
            it.name == ToolApprovalEventHandler.EVENT_APPROVAL_REQUEST &&
                it !in segment
        }
            ?.let { toolApprovalEventHandler.extractToolCallId(it.name, it.data)?.second }
        val requester by lazy {
            val userId = requireNotNull(agentChatRepository.findById(chatId)) { "대화가 없습니다: $chatId" }.userId
            userId to userNameHandler.requireName(userId)
        }

        var registered = false
        segment.forEach { frame ->
            when (frame.name) {
                TurnFrames.EVENT_THINKING_DELTA -> payloads.thinkingText(frame.data)
                    ?.let { appendAgentChatMessageHandler.appendThinking(chatId, turnId, it) }

                in ToolApprovalEventHandler.APPROVAL_EVENTS -> {
                    val (userId, requestedBy) = requester
                    val approvalId = toolApprovalEventHandler.handle(
                        chatId,
                        turnId,
                        userId,
                        requestedBy,
                        frame.name,
                        frame.data,
                        toolCallIdToTool,
                        toolCallIdToArgs,
                        toolCallIdToLabel,
                        toolCallIdToTarget,
                        fallbackTool,
                    ) { text, toolName, decision, toolStatus, url, targets ->
                        appendAgentChatMessageHandler.appendTool(
                            chatId,
                            turnId,
                            text,
                            toolName,
                            decision,
                            toolStatus,
                            url,
                            targets,
                        )
                    }
                    if (frame === segment.last() && approvalId != null) registered = true
                }
            }
        }
        if (status == AgentChatTurnStatus.WAITING_APPROVAL && !registered) {
            log.warn("승인 등록에 실패해 카드를 안 세웁니다: chatId={}, turnId={}", chatId, turnId)
            return false
        }

        val answer = when (status) {
            AgentChatTurnStatus.COMPLETED -> content
            AgentChatTurnStatus.CANCELLED, AgentChatTurnStatus.FAILED -> TurnFrames.partialAnswerOf(segment)
            else -> null
        }
        answer?.let { appendAgentChatMessageHandler.appendAssistant(chatId, turnId, it, refs) }
        return true
    }

    private fun terminalFrameOf(
        turnId: String,
        status: AgentChatTurnStatus,
        code: TurnFailureCode?,
    ): Pair<String, String>? = when (status) {
        AgentChatTurnStatus.FAILED -> {
            val failure = requireNotNull(code)
            TurnFrames.EVENT_TURN_FAILED to
                """{"turnId":"$turnId","code":"${failure.name}","retryable":${failure.retryable}}"""
        }

        AgentChatTurnStatus.CANCELLED -> TurnFrames.EVENT_TURN_CANCELLED to """{"turnId":"$turnId"}"""

        else -> null
    }

    /** 롤백된 정산이 프레임을 남기면 안 된다. 쓰기 실패는 warn 만 — DB 가 정본이고 리더는 재접속으로 닫힌다. */
    private fun appendAfterCommit(turnId: String, name: String, data: String) {
        TransactionSynchronizationManager.registerSynchronization(
            object : TransactionSynchronization {
                override fun afterCommit() {
                    runCatching { writer.append(turnId, name, data) }
                        .onFailure {
                            log.warn(
                                "종료 프레임을 못 썼습니다: turnId={}, event={}, reason={}",
                                turnId,
                                name,
                                it.javaClass.simpleName,
                            )
                        }
                }
            },
        )
    }

    private fun outcomeOf(status: AgentChatTurnStatus, code: TurnFailureCode?): String = when (status) {
        AgentChatTurnStatus.COMPLETED -> AgentChatMetrics.OUTCOME_COMPLETED

        AgentChatTurnStatus.WAITING_APPROVAL -> AgentChatMetrics.OUTCOME_WAITING_APPROVAL

        AgentChatTurnStatus.CANCELLED -> AgentChatMetrics.OUTCOME_CANCELLED

        AgentChatTurnStatus.FAILED ->
            if (code ==
                TurnFailureCode.UPSTREAM_ERROR
            ) {
                AgentChatMetrics.OUTCOME_UPSTREAM_ERROR
            } else {
                AgentChatMetrics.OUTCOME_FAILED
            }

        AgentChatTurnStatus.IN_PROGRESS -> AgentChatMetrics.OUTCOME_FAILED
    }
}
