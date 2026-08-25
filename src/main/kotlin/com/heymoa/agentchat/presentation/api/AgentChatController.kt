package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.CreateAgentChatService
import com.heymoa.agentchat.application.GetAgentChatMessagesService
import com.heymoa.agentchat.application.RelayAgentChatMessageService
import com.heymoa.agentchat.application.ResolveToolApprovalService
import com.heymoa.agentchat.infra.AgentChatExecutorConfig.Companion.AGENT_CHAT_HEARTBEAT_SCHEDULER
import com.heymoa.agentchat.infra.AgentChatExecutorConfig.Companion.AGENT_CHAT_TURN_EXECUTOR
import com.heymoa.agentchat.presentation.api.dto.AgentChatMessagesResponse
import com.heymoa.agentchat.presentation.api.dto.AgentChatResponse
import com.heymoa.agentchat.presentation.api.dto.CreateAgentChatRequest
import com.heymoa.agentchat.presentation.api.dto.ResolveToolApprovalRequest
import com.heymoa.agentchat.presentation.api.dto.SendAgentChatMessageRequest
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import jakarta.servlet.http.HttpServletResponse
import jakarta.validation.Valid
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
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.atomic.AtomicBoolean

@RestController
class AgentChatController(
    private val createAgentChatService: CreateAgentChatService,
    private val getAgentChatMessagesService: GetAgentChatMessagesService,
    private val relayAgentChatMessageService: RelayAgentChatMessageService,
    private val resolveToolApprovalService: ResolveToolApprovalService,
    @Qualifier(AGENT_CHAT_TURN_EXECUTOR) private val taskExecutor: TaskExecutor,
    @Qualifier(AGENT_CHAT_HEARTBEAT_SCHEDULER) private val heartbeatScheduler: ScheduledExecutorService,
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

    @PostMapping("/v1/agent-chats/{chatId}/messages", produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun sendMessage(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) chatId: String,
        @Valid @RequestBody request: SendAgentChatMessageRequest,
        response: HttpServletResponse,
    ): SseEmitter {
        // ★ **검증이 스트림보다 먼저다.** 헤더를 쓴 뒤에는 상태 코드로 못 알려서, 남의 회의록을
        // 물어봐도 반쯤 열린 SSE 로 답하게 된다. 소유권(404)과 범위 경계(400)를 여기서 동기로 본다.
        // 통과하면 **제목까지 채운** 범위가 나오므로 턴이 제목을 다시 안 당긴다.
        val scope = relayAgentChatMessageService.requireOwnedChatWithScope(
            principal.userId,
            chatId,
            request.noteIds,
            request.projectIds,
        )
        // 프록시가 스트림을 버퍼링하면 토큰이 통째로 도착한다 (APP-229).
        response.disableProxyBuffering()
        val emitter = SseEmitter(SSE_TIMEOUT_MS)
        // emitter가 끊겨도 중계 작업은 취소되지 않는다. 승인 대기 중에는 이름 있는 이벤트가 없어
        // emitter.send가 실패로 알려주지도 못하므로, 신호를 넘겨 중계가 스스로 멈추게 한다 —
        // 그러지 않으면 끊긴 연결이 절대 상한(30분)까지 전용 executor 스레드를 점유한다.
        val cancelled = AtomicBoolean(false)
        emitter.onTimeout { cancelled.set(true) }
        emitter.onError { cancelled.set(true) }
        try {
            taskExecutor.execute {
                runCatching {
                    // 중계가 도는 동안 독립 타이머가 keepalive comment를 발행한다(upstream이 조용해도).
                    // send는 passthrough와 같은 lock으로 직렬화된다.
                    withHeartbeat(heartbeatScheduler, emitter, cancelled) { send ->
                        // passthrough: AI가 만든 이벤트명/데이터를 변환 없이 그대로 web으로 흘려보낸다.
                        relayAgentChatMessageService.relay(
                            principal.userId,
                            chatId,
                            request.message,
                            scope,
                            cancelled::get,
                            send,
                        )
                    }
                }.onSuccess { emitter.complete() }
                    .onFailure { e ->
                        // 중계의 수명·outcome은 RelayAgentChatMessageService가 한 줄로 남긴다.
                        // 여기서는 그것이 못 보는 것 — 예외의 정체 — 만 남기고, **취소는 남기지
                        // 않는다.** 클라이언트가 창을 닫은 것이라 정상 흐름이고, 이미
                        // outcome=cancelled로 찍혀 있다. 지금까지는 이것까지 WARN이라
                        // 프로덕션 로그에서 진짜 실패와 구분되지 않았다 (APP-405).
                        if (!cancelled.get()) log.warn("agent 채팅 중계 실패: chatId={}, {}", chatId, e.message)
                        emitter.completeWithError(e)
                    }
            }
        } catch (e: TaskRejectedException) {
            // 동시 스트림 상한 초과: 큐잉하지 않고 즉시 거부하고 web에 오류로 알린다.
            log.warn("agent 채팅 SSE 동시 상한 초과로 거부: chatId={}", chatId)
            emitter.completeWithError(e)
        }
        return emitter
    }

    @PostMapping("/v1/agent-chats/{chatId}/approvals/{approvalId}")
    fun resolveApproval(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) chatId: String,
        @PathVariable @Size(min = 13, max = 13) approvalId: String,
        @Valid @RequestBody request: ResolveToolApprovalRequest,
    ): ResponseEntity<Unit> {
        resolveToolApprovalService(principal.userId, chatId, approvalId, request.decision)
        return ResponseEntity.noContent().build()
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
    }
}
