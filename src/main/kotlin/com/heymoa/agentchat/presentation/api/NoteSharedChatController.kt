package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.GetNoteSharedChatMessagesService
import com.heymoa.agentchat.application.NoteSharedChatLockHandler.Companion.LOCK_TTL_SECONDS
import com.heymoa.agentchat.application.RelayNoteSharedChatMessageService
import com.heymoa.agentchat.infra.AgentChatExecutorConfig.Companion.AGENT_CHAT_SSE_EXECUTOR
import com.heymoa.agentchat.presentation.api.dto.NoteSharedChatResponse
import com.heymoa.agentchat.presentation.api.dto.SendAgentChatMessageRequest
import com.heymoa.common.presentation.api.response.AppResponse
import com.heymoa.common.presentation.api.security.UserPrincipal
import jakarta.validation.Valid
import jakarta.validation.constraints.Size
import org.slf4j.LoggerFactory
import org.springframework.beans.factory.annotation.Qualifier
import org.springframework.core.task.TaskExecutor
import org.springframework.core.task.TaskRejectedException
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
class NoteSharedChatController(
    private val getNoteSharedChatMessagesService: GetNoteSharedChatMessagesService,
    private val relayNoteSharedChatMessageService: RelayNoteSharedChatMessageService,
    @Qualifier(AGENT_CHAT_SSE_EXECUTOR) private val taskExecutor: TaskExecutor,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    @GetMapping("/v1/notes/{noteId}/chat/messages")
    fun history(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
    ): ResponseEntity<AppResponse<NoteSharedChatResponse>> {
        val result = getNoteSharedChatMessagesService(principal.userId, noteId)
        return ResponseEntity.ok(AppResponse.success(NoteSharedChatResponse.from(result)))
    }

    @PostMapping("/v1/notes/{noteId}/chat/messages", produces = [MediaType.TEXT_EVENT_STREAM_VALUE])
    fun sendMessage(
        @AuthenticationPrincipal principal: UserPrincipal,
        @PathVariable @Size(min = 13, max = 13) noteId: String,
        @Valid @RequestBody request: SendAgentChatMessageRequest,
    ): SseEmitter {
        // fail-fast: 스트림을 열기 전에 멤버십(404)·회의 ACTIVE(409)·잠금 가용성(409)을 동기 검증한다.
        // 잠금 "획득"은 relay 트랜잭션에서 재검증한다(TOCTOU는 그쪽이 최종 판단).
        relayNoteSharedChatMessageService.requireSendable(principal.userId, noteId)
        val emitter = SseEmitter(SSE_TIMEOUT_MS)
        try {
            taskExecutor.execute {
                runCatching {
                    relayNoteSharedChatMessageService.relay(principal.userId, noteId, request.message) { name, data ->
                        // passthrough: AI가 만든 이벤트명/데이터를 변환 없이 그대로 web으로 흘려보낸다.
                        emitter.send(SseEmitter.event().name(name).data(data))
                    }
                }.onSuccess { emitter.complete() }
                    .onFailure { e ->
                        log.warn("공유 챗봇 중계 실패: noteId={}, {}", noteId, e.message)
                        emitter.completeWithError(e)
                    }
            }
        } catch (e: TaskRejectedException) {
            // 동시 스트림 상한 초과: 큐잉하지 않고 즉시 거부하고 web에 오류로 알린다.
            log.warn("공유 챗봇 SSE 동시 상한 초과로 거부: noteId={}", noteId)
            emitter.completeWithError(e)
        }
        return emitter
    }

    companion object {
        // 스트림 타임아웃을 입력 잠금 TTL과 같은 값으로 묶어 "잠금은 살아 있는데 스트림만 끊긴" 구간을 만들지 않는다.
        private const val SSE_TIMEOUT_MS = LOCK_TTL_SECONDS * 1000
    }
}
