package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.CreateAgentChatService
import com.heymoa.agentchat.application.GetAgentChatMessagesService
import com.heymoa.agentchat.application.RelayAgentChatMessageService
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.agentchat.infra.AgentChatExecutorConfig.Companion.AGENT_CHAT_SSE_EXECUTOR
import com.heymoa.agentchat.presentation.api.dto.AgentChatMessagesResponse
import com.heymoa.agentchat.presentation.api.dto.AgentChatResponse
import com.heymoa.agentchat.presentation.api.dto.CreateAgentChatRequest
import com.heymoa.agentchat.presentation.api.dto.SendAgentChatMessageRequest
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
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
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter

@RestController
class AgentChatController(
    private val createAgentChatService: CreateAgentChatService,
    private val getAgentChatMessagesService: GetAgentChatMessagesService,
    private val relayAgentChatMessageService: RelayAgentChatMessageService,
    @Qualifier(AGENT_CHAT_SSE_EXECUTOR) private val taskExecutor: TaskExecutor,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @PostMapping("/v1/agent-chats")
    fun create(
        @AuthenticationPrincipal principal: UserPrincipal,
        @Valid @RequestBody request: CreateAgentChatRequest,
    ): ResponseEntity<AppResponse<AgentChatResponse>> {
        // Task 5 재작성 전 임시 브릿지: 현재 요청 계약은 note scope만 표현하므로 noteId가 필수다.
        val command = CreateAgentChatCommand(
            scope = AgentChatScope.NOTE,
            workspaceId = null,
            noteId = requireNotNull(request.noteId) { "Task 5 재작성 전 임시로 noteId가 필요합니다." },
            title = request.title,
        )
        val result = createAgentChatService(principal.userId, command)
        return ResponseEntity.status(HttpStatus.CREATED).body(AppResponse.success(AgentChatResponse.from(result)))
    }

    @PostMapping("/v1/agent-chats/{chatId}/messages", produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun sendMessage(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) chatId: String,
        @Valid @RequestBody request: SendAgentChatMessageRequest,
    ): SseEmitter {
        // fail-fast: 스트림을 열기 전에 소유권을 동기 검증한다. 없는/남의 채팅이면 SSE를 반쯤 열지 않고
        // 깔끔한 404(AGENT_CHAT_NOT_FOUND)로 응답한다. relay는 트랜잭션 내에서 재검증(자체 완결).
        relayAgentChatMessageService.requireOwnedChat(principal.userId, chatId)
        val emitter = SseEmitter(SSE_TIMEOUT_MS)
        try {
            taskExecutor.execute {
                runCatching {
                    relayAgentChatMessageService.relay(principal.userId, chatId, request.message) { name, data ->
                        // passthrough: AI가 만든 이벤트명/데이터를 변환 없이 그대로 web으로 흘려보낸다.
                        emitter.send(SseEmitter.event().name(name).data(data))
                    }
                }.onSuccess { emitter.complete() }
                    .onFailure { e ->
                        log.warn("agent 채팅 중계 실패: chatId={}, {}", chatId, e.message)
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

    @GetMapping("/v1/agent-chats/{chatId}/messages")
    fun history(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) chatId: String,
    ): ResponseEntity<AppResponse<AgentChatMessagesResponse>> {
        val messages = AgentChatMessagesResponse.from(getAgentChatMessagesService(principal.userId, chatId))
        return ResponseEntity.ok(AppResponse.success(messages))
    }

    companion object {
        private const val SSE_TIMEOUT_MS = 300_000L
    }
}
