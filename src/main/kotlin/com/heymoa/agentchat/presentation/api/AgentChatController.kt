package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.AgentChatEventBuffer
import com.heymoa.agentchat.application.AgentChatEventLog
import com.heymoa.agentchat.application.AgentChatEventPublishHandler
import com.heymoa.agentchat.application.AgentChatTurnRepository
import com.heymoa.agentchat.application.CancelAgentChatTurnService
import com.heymoa.agentchat.application.CreateAgentChatService
import com.heymoa.agentchat.application.GetAgentChatMessagesService
import com.heymoa.agentchat.application.GetAgentChatsService
import com.heymoa.agentchat.application.RelayAgentChatMessageService
import com.heymoa.agentchat.application.StartAgentChatTurnHandler
import com.heymoa.agentchat.application.SubscribeAgentChatEventsService
import com.heymoa.agentchat.application.ToolApprovalResolutionHandler
import com.heymoa.agentchat.application.dto.AgentChatEvent
import com.heymoa.agentchat.application.exception.AgentChatSubscriptionRejectedException
import com.heymoa.agentchat.domain.AgentChatTurnStatus
import com.heymoa.agentchat.domain.TurnFailureCode
import com.heymoa.agentchat.infra.AgentChatExecutorConfig.Companion.AGENT_CHAT_SUBSCRIPTION_EXECUTOR
import com.heymoa.agentchat.infra.AgentChatExecutorConfig.Companion.AGENT_CHAT_TURN_EXECUTOR
import com.heymoa.agentchat.presentation.api.dto.AgentChatMessagesResponse
import com.heymoa.agentchat.presentation.api.dto.AgentChatResponse
import com.heymoa.agentchat.presentation.api.dto.AgentChatsResponse
import com.heymoa.agentchat.presentation.api.dto.CreateAgentChatRequest
import com.heymoa.agentchat.presentation.api.dto.ResolveToolApprovalRequest
import com.heymoa.agentchat.presentation.api.dto.SendAgentChatMessageRequest
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import jakarta.servlet.http.HttpServletResponse
import jakarta.validation.Valid
import jakarta.validation.constraints.Min
import jakarta.validation.constraints.Size
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.TaskRejectedException
import org.springframework.http.HttpStatus
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RequestParam
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.time.Instant

@RestController
class AgentChatController(
    private val createAgentChatService: CreateAgentChatService,
    private val getAgentChatMessagesService: GetAgentChatMessagesService,
    private val getAgentChatsService: GetAgentChatsService,
    private val relayAgentChatMessageService: RelayAgentChatMessageService,
    private val toolApprovalResolutionHandler: ToolApprovalResolutionHandler,
    private val cancelAgentChatTurnService: CancelAgentChatTurnService,
    private val startAgentChatTurnHandler: StartAgentChatTurnHandler,
    private val turnRepository: AgentChatTurnRepository,
    private val eventBuffer: AgentChatEventBuffer,
    private val eventPublishHandler: AgentChatEventPublishHandler,
    private val subscribeAgentChatEventsService: SubscribeAgentChatEventsService,
    private val eventLog: AgentChatEventLog,
    @Qualifier(AGENT_CHAT_TURN_EXECUTOR) private val turnExecutor: TaskExecutor,
    @Qualifier(AGENT_CHAT_SUBSCRIPTION_EXECUTOR) private val subscriptionExecutor: TaskExecutor,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * **컬렉션은 소유자 아래 중첩한다.** 이 저장소가 `notes` 에서 이미 쓰던 말이고, 그래서
     * 요청 본문에 `workspaceId` 가 없다 — 경로가 말한다.
     */
    @PostMapping("/v1/workspaces/{workspaceId}/agent-chats")
    fun create(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
        @Valid @RequestBody request: CreateAgentChatRequest,
    ): ResponseEntity<AppResponse<AgentChatResponse>> {
        val result = createAgentChatService(principal.userId, workspaceId, request.toCommand())
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(AgentChatResponse.from(result)))
    }

    /**
     * 그 워크스페이스의 **내** 대화 목록.
     *
     * **대화는 개인 것이다** — 워크스페이스만으로 좁히면 같은 워크스페이스에 있는 남의 대화
     * 제목이 통째로 나간다. 질의도 인덱스도 첫 축이 유저다.
     *
     * **권한은 404 다.** 워크스페이스 멤버가 아니면 존재를 은닉한다 — 생성과 같은 규칙이다.
     */
    @GetMapping("/v1/workspaces/{workspaceId}/agent-chats")
    fun chats(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) workspaceId: String,
    ): ResponseEntity<AppResponse<AgentChatsResponse>> {
        val chats = AgentChatsResponse.from(getAgentChatsService(principal.userId, workspaceId))
        return ResponseEntity.ok(AppResponse.success(chats))
    }

    /**
     * ★ **턴을 세우고 나서 구독을 붙인다. 둘은 서로를 모른다.**
     *
     * 예전에는 이 요청 하나가 곧 턴의 수명이었다 — 탭을 닫으면 답이 통째로 사라졌다. 이제
     * 릴레이는 자기 스레드에서 돌고 브라우저는 이벤트 버퍼에 붙을 뿐이라, **끊김은 구독
     * 해제일 뿐이다.**
     */
    @PostMapping("/v1/agent-chats/{chatId}/messages", produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun sendMessage(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) chatId: String,
        @Valid @RequestBody request: SendAgentChatMessageRequest,
        response: HttpServletResponse,
    ): SseEmitter {
        // ★ **검증이 스트림보다 먼저다.** 헤더를 쓴 뒤에는 상태 코드로 못 알려서, 남의 회의록을
        // 물어봐도 반쯤 열린 SSE 로 답하게 된다. 소유권(404)·범위 경계(400)·도는 턴(409)을
        // 여기서 동기로 본다. 통과하면 **제목까지 채운** 범위가 나온다.
        val scope = relayAgentChatMessageService.requireOwnedChatWithScope(
            principal.userId,
            chatId,
            request.noteIds,
            request.projectIds,
        )
        val started = startAgentChatTurnHandler.start(principal.userId, chatId, request.message, scope)

        // **선에 turnId 를 실어 주는 유일한 자리다.** 화면의 중지 버튼이 이 값을 기다리므로
        // 빠지면 중지가 아예 안 눌린다. 릴레이보다 먼저 발행해야 이 턴의 첫 프레임이 된다.
        eventPublishHandler.publish(
            chatId,
            EVENT_TURN_STARTED,
            """{"turnId":"${started.turnId}","startSeq":${started.startSeq}}""",
        )
        val subscription = eventBuffer.subscribe(chatId)

        // 프록시가 스트림을 버퍼링하면 토큰이 통째로 도착한다 (APP-229).
        response.disableProxyBuffering()
        val emitter = SseEmitter(SSE_TIMEOUT_MS)

        // 턴을 **먼저** 띄운다. 구독이 거부돼도 답은 계속 만들어져야 하기 때문이다.
        try {
            turnExecutor.execute {
                relayAgentChatMessageService.relay(principal.userId, chatId, started.turnId, request.message, scope)
            }
        } catch (e: TaskRejectedException) {
            // **거부가 조용히 사라지면 안 된다.** 턴 행이 이미 있어서 화면이 영원히 스피너가 된다.
            log.warn("agent 채팅 턴 실행 거부: chatId={}, turnId={}", chatId, started.turnId)
            failTurn(chatId, started.turnId, e)
        }

        // 구독 거부는 **503 일 뿐 턴은 계속 돈다.** 브라우저가 다시 붙으면 이어받는다.
        //
        // ★ **지난 턴의 번호는 버린다(`drainThrough`).** 「중지」는 턴 행을 굳히고
        // `turn_cancelled` 를 쏘지만 **릴레이는 그것을 곧바로 모른다** — 진전 확인이
        // `PROGRESS_INTERVAL`(1.5초)마다라 그 사이의 토큰이 계속 버퍼로 나간다. 그것들은
        // 재생 울타리(`replayFrom`) **뒤**에 쌓이므로, 다음 질문의 구독이 붙는 순간 통째로
        // 부어져 **2번 답 자리에 1번 답의 꼬리가 먼저 흐른다.**
        //
        // `startSeq` 는 이 턴 **직전의 마지막 번호**라 그 아래는 정의상 전부 지난 턴의
        // 것이다. 승인 재개 경로가 같은 이유로 이미 같은 값을 쓴다.
        try {
            subscriptionExecutor.execute { pump(subscription, emitter, drainThrough = started.startSeq) }
        } catch (e: TaskRejectedException) {
            subscription.close()
            log.warn("agent 채팅 구독 상한 초과로 거부: chatId={}, turnId={}", chatId, started.turnId)
            throw AgentChatSubscriptionRejectedException()
        }
        return emitter
    }

    /**
     * ★ **이어받을 자리는 이것 하나다.**
     *
     * **`Last-Event-ID` 헤더를 안 받는다.** 화면이 표준 `EventSource` 가 아니라 `fetch` 로
     * 직접 파싱해서 그 헤더를 안 보내고(교차 출처면 사전 요청도 붙는다), 소비자가 없는 입력을
     * 남겨 두면 **우선순위 규칙만 거짓말로 남는다.**
     *
     * **검증이 스트림보다 먼저다.** 서비스가 돌아온 뒤에야 emitter 를 만든다 — 헤더를 쓴 뒤에는
     * 상태 코드를 못 내서 남의 대화도 반쯤 열린 SSE 로 답하게 된다. POST 경로가 이미 한 번
     * 봤어도 여기서 또 보는 이유는, 이것이 **`GET /events` 의 유일한 문**이라 우회할 자리를
     * 남기면 안 되기 때문이다.
     */
    @GetMapping("/v1/agent-chats/{chatId}/events", produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun subscribeEvents(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) chatId: String,
        @RequestParam(required = false, defaultValue = "0") @Min(0) after: Long,
        response: HttpServletResponse,
    ): SseEmitter {
        val stream = subscribeAgentChatEventsService(principal.userId, chatId, after)

        // 프록시가 스트림을 버퍼링하면 토큰이 통째로 도착한다 (APP-229).
        response.disableProxyBuffering()
        val emitter = SseEmitter(SSE_TIMEOUT_MS)
        try {
            subscriptionExecutor.execute {
                pump(stream.subscription, emitter, stream.replay, stream.drainThrough, stream.keepOpen)
            }
        } catch (e: TaskRejectedException) {
            // **구독을 반드시 뗀다.** 안 떼면 보관 만료 청소가 이 대화를 영영 건너뛴다.
            stream.close()
            log.warn(
                "agent 채팅 이어받기 구독 상한 초과로 거부: chatId={}, after={}, reason={}",
                chatId,
                after,
                e.message,
            )
            throw AgentChatSubscriptionRejectedException()
        }
        return emitter
    }

    /** 실행이 거부된 턴을 굳히고 알린다. 굳힌 쪽만 쏜다 — 두 벌이 되면 화면에 실패가 둘 뜬다. */
    private fun failTurn(chatId: String, turnId: String, cause: Exception) {
        val code = TurnFailureCode.CAPACITY_EXCEEDED
        if (turnRepository.settle(turnId, AgentChatTurnStatus.FAILED, code, Instant.now())) {
            eventPublishHandler.publish(
                chatId,
                EVENT_TURN_FAILED,
                """{"turnId":"$turnId","code":"${code.name}","retryable":${code.retryable}}""",
            )
        } else {
            log.warn("거부된 턴이 이미 확정돼 있었습니다: turnId={}, {}", turnId, cause.message)
        }
    }

    /**
     * 「중지」. **본문이 없고 204를 준다.**
     *
     * `DELETE`로 안 쓴다 — 턴 행은 `CANCELLED`로 남고 화면이 그것을 읽는다. 지웠다고 말하는
     * 것은 거짓말이다.
     */
    @PostMapping("/v1/agent-chats/{chatId}/turns/{turnId}/cancel")
    fun cancelTurn(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) chatId: String,
        @PathVariable @Size(min = 13, max = 13) turnId: String,
    ): ResponseEntity<Unit> {
        cancelAgentChatTurnService(principal.userId, chatId, turnId)
        return ResponseEntity.noContent().build()
    }

    /**
     * ★ **승인 클릭이 답의 나머지 절반을 나르는 새 스트림을 연다.**
     *
     * 예전에는 204 였고 재개 프레임이 1차 스트림으로 왔다. 그러면 승인 대기 동안 그 연결이
     * 살아 있어야 하는데 **사람을 기다리는 시간은 연결이 버티는 시간보다 길다** — 프록시
     * 타임아웃 하나에 턴이 죽고, 그 대기가 릴레이 슬롯을 먹어 **대기 상한이 제품 판단이 아니라
     * 연결 예산이 된다.**
     *
     * **본문은 `decision` 한 필드뿐이다.** 질문도 범위도 안 읽는다 — 그 둘은 그 턴의 `USER`
     * 행에서 다시 읽는다. 브라우저가 보낸 값을 믿으면 **승인 한 번으로 다른 질문·다른 범위를
     * 실행시킬 수 있다.**
     *
     * **경로 끝이 `resolve` 다.** 이 저장소는 상태 전이를 마지막 세그먼트에 적는다 —
     * `{id}` 로 끝나는 POST 는 「그 id 로 무엇을 만든다」로 읽혀서 결정을 싣는 요청과 안 맞는다.
     */
    @PostMapping(
        "/v1/agent-chats/{chatId}/approvals/{approvalId}/resolve",
        produces = [MediaType.TEXT_EVENT_STREAM_VALUE],
    )
    fun resolveApproval(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) chatId: String,
        @PathVariable @Size(min = 13, max = 13) approvalId: String,
        @RequestParam(required = false) @Min(0) after: Long?,
        @Valid @RequestBody request: ResolveToolApprovalRequest,
        response: HttpServletResponse,
    ): SseEmitter {
        // ★ **검증이 스트림보다 먼저다.** 게이트 넷과 claim·턴 되돌리기가 여기서 끝난다.
        val claimed = toolApprovalResolutionHandler.validateAndClaim(principal.userId, chatId, approvalId)

        // ★ **커서를 executor 에 던지기 전에 집는다.** `after` 가 없으면 이 재개가 뗀 블록의
        // 시작으로 떨어지는데, 늦게 읽으면 **이미 나간 프레임 뒤**를 가리켜 조용히 버려진다.
        // 실행이 번호를 발급하기 시작하기 전이 유일하게 맞는 시점이다.
        //
        // ★ **승인 종료 프레임 뒤로 올린다.** 승인 대기 중 새로고침한 화면의 커서는 그 턴의
        // `startSeq` 라 승인 카드보다 **앞**이고, 그대로 구독하면 재생에 그 카드가 섞인다.
        // 카드는 스트림을 닫는 프레임이라 **재개 프레임을 읽기도 전에 이 응답이 끝난다** —
        // ai 재개는 도는데 사용자는 옛 카드까지만 받는다.
        //
        // 그래서 `after` 는 여기서 **앞으로만 건너뛴다.** 답의 앞부분은 이 스트림이 나르지
        // 않는다 — 승인 대기 중에는 스트림을 안 열기로 했으므로 화면도 그것을 안 기다린다.
        val resumeFrom = eventLog.maxSeq(chatId) ?: 0
        val cursor = maxOf(after ?: 0, resumeFrom)
        val stream = subscribeAgentChatEventsService(principal.userId, chatId, cursor)

        response.disableProxyBuffering()
        val emitter = SseEmitter(SSE_TIMEOUT_MS)
        try {
            turnExecutor.execute {
                // **재개를 같은 릴레이 함수에 태운다** — 도구 토큰 재조회와 현재 멤버십
                // 재검증이 딸려온다. 갈라 짜면 둘이 갈리는 순간이 곧 「죽은 토큰으로 실행」과
                // 「빠진 사람이 승인」이다.
                relayAgentChatMessageService.relay(
                    principal.userId,
                    chatId,
                    claimed.turnId,
                    claimed.message,
                    claimed.scope,
                    resumeApprovalId = approvalId,
                    decision = request.decision,
                    resumeTool = claimed.tool,
                )
            }
        } catch (e: TaskRejectedException) {
            // ★ **메시지 전송과 반대다.** 그쪽은 굳혀야 무한 스피너를 면하지만, 여기서 굳히면
            // **답을 절반 받은 턴이 죽는다.** 되돌려서 잠시 뒤 다시 누를 수 있게 둔다.
            stream.close()
            toolApprovalResolutionHandler.releaseClaim(approvalId, claimed.turnId)
            log.warn(
                "agent 채팅 승인 재개 거부: chatId={}, approvalId={}, reason={}",
                chatId,
                approvalId,
                e.message,
            )
            throw AgentChatSubscriptionRejectedException()
        }
        try {
            subscriptionExecutor.execute {
                pump(stream.subscription, emitter, stream.replay, stream.drainThrough, stream.keepOpen)
            }
        } catch (e: TaskRejectedException) {
            // **여기서는 되돌리지 않는다.** 재개가 이미 돌고 있어 답이 만들어지는 중이다 —
            // 구독 거부는 503 일 뿐이고 브라우저가 다시 붙으면 이어받는다.
            stream.close()
            log.warn("agent 채팅 승인 구독 거부: chatId={}, approvalId={}, reason={}", chatId, approvalId, e.message)
            throw AgentChatSubscriptionRejectedException()
        }
        return emitter
    }

    @GetMapping("/v1/agent-chats/{chatId}/messages")
    fun history(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) chatId: String,
    ): ResponseEntity<AppResponse<AgentChatMessagesResponse>> {
        val messages = AgentChatMessagesResponse.from(getAgentChatMessagesService(principal.userId, chatId))
        return ResponseEntity.ok(AppResponse.success(messages))
    }

    companion object {
        /**
         * emitter 타임아웃은 좀비 스트림 방지용 **절대 상한**일 뿐이다
         * (contracts/agent-chat-flow.md "스트림 수명" 행). Spring async timeout은 요청 시작부터의
         * 절대 시간이라 keepalive comment로 리셋되지 않으므로, 승인 대기 상한(300초)과 같은 값이면
         * 대기 중인 스트림이 먼저 끊긴다. 정상 수명 제어는 upstream 유휴 read timeout(60초,
         * AgentChatSseClient)이 한다.
         */
        internal const val SSE_TIMEOUT_MS = 30 * 60 * 1000L

        /** 이 턴의 사실상 첫 프레임. **스트림을 닫지 않는다.** */
        private const val EVENT_TURN_STARTED = "turn_started"

        private const val EVENT_TURN_FAILED = "turn_failed"
    }
}
