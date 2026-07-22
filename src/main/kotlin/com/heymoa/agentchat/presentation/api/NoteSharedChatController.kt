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
        // 스트림을 열기 전에 멤버십(404)·회의 ACTIVE(409)·잠금 획득(409)을 동기 단계에서 끝낸다.
        // 획득을 중계 스레드로 미루면 두 요청이 나란히 통과해 각자 SSE를 연 뒤 패배한 쪽이
        // 계약상 409 JSON 대신 오류로 끝난 스트림을 받는다.
        val lock = relayNoteSharedChatMessageService.acquireLock(principal.userId, noteId)
        val emitter = SseEmitter(SSE_TIMEOUT_MS)
        try {
            taskExecutor.execute {
                runCatching {
                    relayNoteSharedChatMessageService.relay(
                        principal.userId,
                        noteId,
                        request.message,
                        lock,
                    ) { name, data ->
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
            // 중계가 시작되지 않아 아무도 해제해주지 않으므로 여기서 풀지 않으면 TTL만큼 노트가 잠긴다.
            log.warn("공유 챗봇 SSE 동시 상한 초과로 거부: noteId={}", noteId)
            relayNoteSharedChatMessageService.releaseLock(principal.userId, lock)
            emitter.completeWithError(e)
        }
        return emitter
    }

    companion object {
        // 잠금 TTL과 같은 값으로 묶는다. 다만 중계가 더 오래 돌면 잠금은 갱신으로 연장되므로
        // emitter가 먼저 끊긴 구간에는 재전송이 CHAT_LOCKED로 막힌다(중계가 끝나면 해제된다).
        // 근본 해결은 중계 자체의 총 실행시간 상한과 upstream 취소이며 APP-127에서 다룬다.
        private const val SSE_TIMEOUT_MS = LOCK_TTL_SECONDS * 1000
    }
}
