package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.exception.AgentChatStreamException
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.ScopeRef
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.AgentChatMetrics
import com.heymoa.user.application.UserNameHandler
import org.slf4j.LoggerFactory
import org.springframework.stereotype.Service
import org.springframework.web.client.ResourceAccessException
import java.time.Clock
import java.time.Duration
import java.time.Instant

/**
 * agent 채팅 중계: 크리덴셜 → AI SSE 를 읽어 **이벤트 버퍼로 옮김** → 정상 종료 시 assistant tee.
 *
 * ★ **브라우저 연결을 모른다.** 예전에는 `isCancelled` 로 연결 상태를 인자로 받았고, 그래서
 * 와이파이가 끊긴 것뿐인데 턴이 죽었다. 이제 끊김은 **구독 해제일 뿐**이고, 「멈출 때인가」는
 * [AgentChatTurnRepository.touch] 의 반환 행수가 답한다 — 0행이면 취소나 워치독이 밖에서 이미
 * 굳혔다는 뜻이다. **쿼리를 더 안 쓴다.**
 *
 * 이벤트는 [AgentChatEventBuffer] 로 나간다. 구독자가 0이어도 정상이다 — 탭을 닫아도 답이
 * 끝까지 만들어지는 것이 이 이슈의 이유다.
 */
@Service
class RelayAgentChatMessageService(
    private val agentChatAccessHandler: AgentChatAccessHandler,
    private val userNameHandler: UserNameHandler,
    private val appendAgentChatMessageHandler: AppendAgentChatMessageHandler,
    private val toolCredentialsHandler: ToolCredentialsHandler,
    private val toolApprovalEventHandler: ToolApprovalEventHandler,
    private val dispatchAgentChatHandler: DispatchAgentChatHandler,
    private val scopeAccessHandler: ScopeAccessHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val eventPublishHandler: AgentChatEventPublishHandler,
    private val agentChatEventPayloads: AgentChatEventPayloads,
    private val clock: Clock,
    private val metrics: AgentChatMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * ★ **스트림을 열기 전 fail-fast.** 소유권 + 현재 멤버십 + **범위 경계**를 여기서 본다.
     *
     * 헤더를 쓴 뒤에는 상태 코드로 못 알린다 — 남의 회의록을 물어봐도 반쯤 열린 SSE 로
     * 답하게 된다. 그래서 이 검사가 [relay] 밖에 따로 서 있다.
     *
     * 통과하면 **제목까지 채운** 범위를 돌려준다. 턴이 제목을 다시 안 당긴다.
     */
    fun requireOwnedChatWithScope(
        userId: String,
        chatId: String,
        noteIds: List<String>,
        projectIds: List<String>,
    ): List<ScopeRef> {
        val chat = agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
        return scopeAccessHandler.resolveWithin(chat.workspaceId, noteIds, projectIds)
    }

    /**
     * @param resumeApprovalId 값이 있으면 **재개**다 — ai 의 승인 엔드포인트로 붙어 답의 나머지
     * 절반을 받는다. **별도 경로로 안 짜는 이유**는 이 함수가 이미 하는 둘이 재개에도 그대로
     * 필요해서다: **도구 토큰을 그 자리에서 다시 꺼내는 것**(대기가 길어질수록 만료에 걸리는데
     * 승인 대기에는 상한이 없다)과 **현재 멤버십 재검증**. 갈라 짜면 둘을 두 번 쓰게 되고,
     * 그 둘이 갈리는 순간이 곧 「죽은 토큰으로 실행」과 「빠진 사람이 승인」이다.
     */
    fun relay(
        userId: String,
        chatId: String,
        turnId: String,
        message: String,
        scope: List<ScopeRef>,
        resumeApprovalId: String? = null,
        decision: String? = null,
        resumeTool: String? = null,
    ) {
        val ticker = ProgressTicker(chatId, turnId)
        val startedAt = System.nanoTime()
        var eventCount = 0
        // 기본값을 실패로 둔다. 성공 경로가 끝까지 갔을 때만 덮어쓰므로, 중간 어디서 예외가
        // 나든 finally가 그것을 실패로 기록한다 — 잊어서 성공으로 남는 경로가 없다.
        var outcome = AgentChatMetrics.OUTCOME_FAILED
        var failure: Exception? = null
        try {
            val chat = agentChatAccessHandler.requireOwnedChatWithCurrentMembership(userId, chatId)
            val credentials = toolCredentialsHandler.buildForWorkspace(chat.workspaceId)
            val requestedBy = userNameHandler.requireName(userId)
            // 질문 행은 턴 행과 **한 트랜잭션**으로 이미 들어갔다
            // ([AgentChatTurnCreationHandler]). 여기서 또 저장하면 두 벌이 된다.

            // 스트림 스코프 toolCallId→tool 맵. tool_call_result는 toolCallId로만 시작 이벤트와
            // 짝을 이루므로(tool_call_start 또는 tool_approval_request) result tee의 toolName은
            // 이 맵에서 조회한다 — approval row의 "최신 1건" 추정은 조회 도구·다중 도구에서 틀린다.
            val toolCallIdToTool = mutableMapOf<String, String>()
            // 인자는 `tool_call_start` 하나로만 온다. 승인 등록이 `toolCallId` 로 여기서 찾는다.
            val toolCallIdToArgs = mutableMapOf<String, String>()
            // 시작이 말한 사람 말 한 줄. 결과에 할 말이 없을 때 TOOL 행이 이것을 굳힌다 —
            // 안 그러면 턴이 끝나는 순간 화면의 글자가 딴것으로 치환된다.
            val toolCallIdToLabel = mutableMapOf<String, String>()
            // 이 단계가 향한 곳(회의록·프로젝트). TOOL 행의 `refs` 로 굳혀야 흐를 때 서 있던
            // 칩과 머리글의 개수가 히스토리에서도 산다.
            val toolCallIdToTarget = mutableMapOf<String, ScopeRef>()
            var terminalEvent: Pair<String, String>? = null
            val dispatch: (() -> Unit, (String, String) -> Unit) -> String? = if (resumeApprovalId != null) {
                { onLine, onEvent ->
                    dispatchAgentChatHandler.resume(
                        chatId,
                        turnId,
                        resumeApprovalId,
                        requireNotNull(decision),
                        chat.workspaceId,
                        scope,
                        requestedBy,
                        message,
                        credentials.credentials,
                        onLine,
                        onEvent,
                    )
                }
            } else {
                { onLine, onEvent ->
                    dispatchAgentChatHandler.stream(
                        chatId,
                        turnId,
                        chat.workspaceId,
                        scope,
                        requestedBy,
                        message,
                        credentials.credentials,
                        onLine,
                        onEvent,
                    )
                }
            }
            val finalContent = dispatch({
                // 진전 표시를 SSE 입력 행마다 확인한다 — 승인 대기 중에는 이름 있는 이벤트가 없고
                // keepalive comment만 흐르므로 이벤트에만 걸면 그 구간이 통째로 안 밀린다.
                //
                // **touch 한 번이 두 가지를 한다**: updated_at 을 밀어 워치독에게 살아 있다고
                // 알리고, 그 반환 행수로 「밖에서 끝났나」를 답한다. 0행이면 취소나 워치독이
                // 이미 굳혔다는 뜻이라 스스로 빠져나간다 — 막지 않으면 확정된 턴 위로 이벤트가
                // 계속 쌓이고 **답이 실패한 턴에 저장된다**(히스토리엔 답이 있는데 배너는 실패).
                if (ticker.settledOutside()) {
                    outcome = AgentChatMetrics.OUTCOME_CANCELLED
                    throw AgentChatStreamException("턴이 밖에서 확정되었습니다.")
                }
            }) { name, data ->
                eventCount++
                if (name in ToolApprovalEventHandler.TOOL_CALL_ID_SOURCE_EVENTS) {
                    toolApprovalEventHandler.extractToolCallId(name, data)
                        ?.let { (toolCallId, tool) -> toolCallIdToTool[toolCallId] = tool }
                    toolApprovalEventHandler.extractArgs(name, data)
                        ?.let { (toolCallId, args) -> toolCallIdToArgs[toolCallId] = args }
                    toolApprovalEventHandler.extractLabel(name, data)
                        ?.let { (toolCallId, label) -> toolCallIdToLabel[toolCallId] = label }
                    toolApprovalEventHandler.extractTarget(name, data)
                        ?.let { (toolCallId, target) -> toolCallIdToTarget[toolCallId] = target }
                }
                // 승인 3종은 등록·확정·TOOL tee를 태우되 passthrough도 유지한다(터미널 아님).
                var registeredApprovalId: String? = null
                if (name in ToolApprovalEventHandler.APPROVAL_EVENTS) {
                    registeredApprovalId = toolApprovalEventHandler.handle(
                        chatId,
                        turnId,
                        userId,
                        requestedBy,
                        name,
                        data,
                        toolCallIdToTool,
                        toolCallIdToArgs,
                        toolCallIdToLabel,
                        toolCallIdToTarget,
                        resumeTool,
                    ) {
                            content,
                            toolName,
                            decision,
                            status,
                            url,
                            refs,
                        ->
                        appendAgentChatMessageHandler.appendTool(
                            chatId,
                            turnId,
                            content,
                            toolName,
                            decision,
                            status,
                            url,
                            refs,
                        )
                    }
                }
                when (name) {
                    // ★ **생각도 행으로 남는다.** 안 남기면 턴이 히스토리로 넘어갈 때 말이
                    // 사라지고 도구 뼈대만 남는다 — 사용자가 방금 읽은 「전사에서 관련 발화를
                    // 찾습니다」가 새로고침 한 번에 없어진다.
                    //
                    // **passthrough 는 유지한다**(터미널이 아니다). 화면은 흐르는 동안 프레임으로
                    // 그리고, 돌아왔을 때 이 행으로 같은 것을 그린다.
                    EVENT_THINKING_DELTA -> {
                        agentChatEventPayloads.thinkingText(data)
                            ?.let { appendAgentChatMessageHandler.appendThinking(chatId, turnId, it) }
                        publish(chatId, name, data)
                    }

                    EVENT_MESSAGE_END -> terminalEvent = name to data

                    // ★ **승인 카드를 내고 여기서 나간다.** 승인 대기를 연결로 버티지 않는다 —
                    // 사람을 기다리는 시간은 연결이 버티는 시간보다 길고, 그 대기가 릴레이 슬롯을
                    // 먹으면 **대기 상한이 제품 판단이 아니라 연결 예산이 된다.**
                    //
                    // 굳히기가 0행이면 밖에서 이미 끝났다는 뜻이라 카드를 안 세우고 그냥 나간다.
                    ToolApprovalEventHandler.EVENT_APPROVAL_REQUEST -> {
                        // ★ **행이 실제로 생겼을 때만 멈춘다.** 등록은 잘못된 id·필드 누락·중복에
                        // 조용히 실패하는데, 그때도 멈추면 **DB 에 없는 카드가 뜨고 눌러도 404** 이며
                        // 턴은 취소할 때까지 잠긴다. 등록이 실패하면 카드를 안 쏘고 계속 흐른다 —
                        // ai 는 그 승인을 기다리다 자기 타임아웃에 걸리고 그 결과가 선으로 온다.
                        if (registeredApprovalId == null) {
                            log.warn("승인 등록에 실패해 카드를 안 세웁니다: chatId={}, turnId={}", chatId, turnId)
                        } else if (turnRepository.settle(
                                turnId,
                                AgentChatTurnStatus.WAITING_APPROVAL,
                                null,
                                clock.instant(),
                            )
                        ) {
                            publish(chatId, name, data)
                        }
                        // 등록이 실패했으면 멈추지 않고 계속 흐른다 — ai 는 그 승인을 기다리다
                        // 자기 타임아웃에 걸리고 그 결과가 선으로 온다.
                        if (registeredApprovalId != null) {
                            outcome = AgentChatMetrics.OUTCOME_WAITING_APPROVAL
                            throw AgentChatStreamException("승인을 기다립니다.")
                        }
                    }

                    else -> publish(chatId, name, data)
                }
            }
            if (finalContent != null) {
                // ★ **굳히고 나서 저장한다.** 마지막 행을 읽은 직후 중지가 들어오면 취소가 먼저
                // `CANCELLED` 로 굳히고 `turn_cancelled` 를 쏘는데, 여기서 순서를 뒤집으면
                // 그 턴에 **답변 행과 `message_end` 가 함께 남는다** — 화면에 「중지됨」과 답이
                // 같이 뜬다. 발행권을 못 얻었으면 이 답은 버린다.
                if (turnRepository.settle(turnId, AgentChatTurnStatus.COMPLETED, null, clock.instant())) {
                    // ★ **「실제로 본 것」을 함께 굳힌다.** 범위가 담장이 아니라 힌트가 되면서
                    // (`01-턴 §7`) `refs` 가 **「범위 밖까지 봤다」는 유일한 알림 채널**이 됐다 —
                    // 묻는 카드를 없앴으므로 이 값이 안 남으면 새로고침 뒤 알릴 자리가 없다.
                    //
                    // 제목은 안 굳힌다. 조회할 때 재검증이 지금 제목으로 덮으므로, 여기 굳히면
                    // **아무도 안 읽는 제목 스냅샷**이 남는다 (`AgentChatMessage.createUser` 와 같은 규칙).
                    val refs = terminalEvent?.let { (_, data) -> agentChatEventPayloads.refs(data) }.orEmpty()
                    appendAgentChatMessageHandler.appendAssistant(chatId, turnId, finalContent, refs)
                    terminalEvent?.let { (name, data) -> publish(chatId, name, data) }
                } else {
                    log.info("밖에서 확정된 턴이라 답을 버립니다: chatId={}, turnId={}", chatId, turnId)
                }
            }
            // finalContent가 null인 것은 AI가 error 이벤트로 끝냈다는 뜻이다(중계 자체는 정상).
            // 이 둘을 하나로 묶으면 "우리가 깨진 것"과 "AI가 깨진 것"이 지표에서 구분되지 않는다.
            outcome = if (finalContent != null) {
                AgentChatMetrics.OUTCOME_COMPLETED
            } else {
                AgentChatMetrics.OUTCOME_UPSTREAM_ERROR
            }
        } catch (exception: Exception) {
            // 실패의 정체를 finally가 알 수 있게 잡아 둔다. **다시 던지지 않는다** — 이 중계는
            // 요청 스레드가 아니라 턴 실행 스레드에서 도므로, 던져 봐야 받을 곳이 없다.
            // 결과는 턴 행과 terminal 프레임으로 나간다.
            failure = exception
        } finally {
            settleTurn(chatId, turnId, outcome, failure)
            val elapsed = Duration.ofNanos(System.nanoTime() - startedAt)
            metrics.relayFinished(outcome, elapsed)
            // **성공도 남긴다.** 지금까지 agent 채팅은 실패 로그만 있어서 실패율의 분모가 없었고,
            // 7일치 로그에 WARN 6줄이 전부였다. 시작 로그를 따로 두지 않는 것은
            // OutboundHttpLoggingInterceptor가 같은 순간에 이미 "외부 호출 시작"을 남기기 때문이고,
            // 끝나지 않고 매달린 중계는 agentchat.stream.active 게이지가 보여준다.
            if (outcome == AgentChatMetrics.OUTCOME_FAILED) {
                log.warn(
                    "agent 채팅 중계 실패: chatId={}, scopeCount={}, durationMs={}, eventCount={}, reason={}",
                    chatId,
                    scope.size,
                    elapsed.toMillis(),
                    eventCount,
                    failure?.message,
                )
            } else {
                log.info(
                    "agent 채팅 중계 종료: chatId={}, scopeCount={}, outcome={}, durationMs={}, eventCount={}",
                    chatId,
                    scope.size,
                    outcome,
                    elapsed.toMillis(),
                    eventCount,
                )
            }
            // ★ **스트림이 끝났다고 승인을 만료시키지 않는다.** 1차 스트림이 **승인 카드로
            // 정상 종료**하게 되면서, 여기서 잔존 PENDING 을 걷으면 **방금 만든 카드를 스스로
            // 죽인다.** 승인은 사람이 답할 때까지 살고 탈출구는 「중지」 하나다 (APP-487).
        }
    }

    private fun publish(chatId: String, name: String, data: String) = eventPublishHandler.publish(chatId, name, data)

    /**
     * 진전 표시. **중계 하나에 매인 상태다** — 이 서비스는 싱글턴이라 마지막 touch 시각을
     * 필드로 두면 동시에 도는 턴들이 서로의 진전을 삼킨다. 그러면 한 턴이 바쁜 동안 다른 턴은
     * `updated_at` 이 안 밀려 **워치독이 살아 있는 턴을 걷는다.**
     *
     * 토큰마다 UPDATE 하지 않으려고 주기를 두는데, 그 주기가 그대로 **「중지」가 실제로
     * 멎기까지의 창**이 된다 — 화면에서는 즉시인데 그 사이 모델 토큰이 계속 나가고 비용이 든다.
     * 트레이드오프이지 버그가 아니다.
     */
    private inner class ProgressTicker(private val chatId: String, private val turnId: String) {
        private var lastTouchedAt: Instant = Instant.EPOCH

        /** 찍고 **밖에서 끝났으면 true**를 준다. */
        fun settledOutside(): Boolean {
            val now = clock.instant()
            if (now.isBefore(lastTouchedAt.plus(PROGRESS_INTERVAL))) return false
            lastTouchedAt = now
            // **같은 주기에 로그도 굳힌다.** 타이머를 새로 두지 않는 이유는 「진전이 있었다」와
            // 「굳힐 것이 쌓였다」가 같은 사실이기 때문이다 — 토큰이 흐르지 않으면 굳힐 것도 없다.
            //
            // 이 주기가 그대로 **재접속이 잃을 수 있는 최대 구간**이다. 좁히면 UPDATE 가 늘고,
            // 넓히면 돌아온 브라우저가 그만큼을 링에서만 찾게 된다. 트레이드오프이지 버그가 아니다.
            eventPublishHandler.flushPending(chatId)
            return turnRepository.touch(turnId, now) == 0
        }
    }

    /**
     * 턴을 굳히고, **실제로 굳혔을 때만** terminal 프레임을 쏜다.
     *
     * 0행(= false)이면 취소나 워치독이 먼저 굳혔고 그쪽이 자기 프레임을 이미 쐈다는 뜻이다.
     * 여기서 또 쏘면 화면에 실패와 취소가 **둘 다** 뜬다.
     *
     * `message_end`·`turn_cancelled`는 여기서 안 쏜다 — 전자는 성공 경로가 이미 흘려보냈고,
     * 후자는 **취소 요청만** 쏜다(릴레이는 알아채고 스스로 나갈 뿐이다). 두 벌이 되면 안 된다.
     */
    private fun settleTurn(chatId: String, turnId: String, outcome: String, failure: Exception?) {
        // 성공은 답을 저장하기 **전에** 이미 굳혔다(발행권을 그때 얻어야 했다).
        if (outcome == AgentChatMetrics.OUTCOME_COMPLETED) return
        val now = clock.instant()
        // 밖에서 이미 끝난 것을 보고 나온 경우다. 굳힐 것도 쏠 것도 없다.
        if (outcome == AgentChatMetrics.OUTCOME_CANCELLED) return
        // **승인 카드로 정상 종료한 것을 실패로 굳히면 안 된다.** 턴은 이미 WAITING_APPROVAL 로
        // 서 있고, 여기서 FAILED 로 덮으면 승인 클릭이 되돌릴 자리를 잃는다.
        if (outcome == AgentChatMetrics.OUTCOME_WAITING_APPROVAL) return

        val code = failureCodeOf(outcome, failure)
        if (turnRepository.settle(turnId, AgentChatTurnStatus.FAILED, code, now)) {
            publish(
                chatId,
                EVENT_TURN_FAILED,
                """{"turnId":"$turnId","code":"${code.name}","retryable":${code.retryable}}""",
            )
        }
    }

    /**
     * ai 의 `error.code` 문자열을 그대로 쓰지 않는다 — 그쪽 코드 공간은 프롬프트·모델·도구가
     * 늘 때마다 같이 늘어서 화면 분기의 근거로 못 쓴다.
     */
    private fun failureCodeOf(outcome: String, failure: Exception?): TurnFailureCode = when {
        outcome == AgentChatMetrics.OUTCOME_UPSTREAM_ERROR -> TurnFailureCode.UPSTREAM_ERROR

        failure is AgentChatStreamException -> failure.failureCode

        // 연결 거부·DNS 실패·connect/read timeout 은 `RestClient` 가 이것으로 던진다.
        // **일시적인 upstream 장애다** — INTERNAL_ERROR 로 굳히면 재시도 버튼이 사라진다.
        failure is ResourceAccessException -> TurnFailureCode.UPSTREAM_ERROR

        else -> TurnFailureCode.INTERNAL_ERROR
    }

    companion object {
        private const val EVENT_MESSAGE_END = "message_end"
        private const val EVENT_THINKING_DELTA = "thinking_delta"

        /** 실패로 굳힌 쪽이 쏜다. **사람이 읽을 문구를 안 싣는다** — 화면이 닫힌 코드로 만든다. */
        private const val EVENT_TURN_FAILED = "turn_failed"

        /**
         * 진전을 찍는 주기. **안 잰 값이다.** 토큰마다 UPDATE 하지 않으려는 값인데, 그대로
         * 「중지」가 실제로 멎기까지의 창이 된다.
         */
        private val PROGRESS_INTERVAL: Duration = Duration.ofMillis(1500)
    }
}
