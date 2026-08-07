package com.heymoa.agentchat.presentation.api

import com.heymoa.agentchat.application.GetNoteSharedChatMessagesService
import com.heymoa.agentchat.application.RelayNoteSharedChatMessageService
import com.heymoa.agentchat.infra.AgentChatExecutorConfig.Companion.AGENT_CHAT_HEARTBEAT_SCHEDULER
import com.heymoa.agentchat.infra.AgentChatExecutorConfig.Companion.AGENT_CHAT_SSE_EXECUTOR
import com.heymoa.agentchat.presentation.api.dto.NoteSharedChatResponse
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
import org.springframework.http.MediaType
import org.springframework.http.ResponseEntity
import org.springframework.security.core.annotation.AuthenticationPrincipal
import org.springframework.web.bind.annotation.GetMapping
import org.springframework.web.bind.annotation.PathVariable
import org.springframework.web.bind.annotation.PostMapping
import org.springframework.web.bind.annotation.RequestBody
import org.springframework.web.bind.annotation.RestController
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter
import java.util.concurrent.ScheduledExecutorService
import java.util.concurrent.atomic.AtomicBoolean

@RestController
class NoteSharedChatController(
    private val getNoteSharedChatMessagesService: GetNoteSharedChatMessagesService,
    private val relayNoteSharedChatMessageService: RelayNoteSharedChatMessageService,
    @Qualifier(AGENT_CHAT_SSE_EXECUTOR) private val taskExecutor: TaskExecutor,
    @Qualifier(AGENT_CHAT_HEARTBEAT_SCHEDULER) private val heartbeatScheduler: ScheduledExecutorService,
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
        response: HttpServletResponse,
    ): SseEmitter {
        // 스트림을 열기 전에 멤버십(404)·회의 ACTIVE(409)·잠금 획득(409)을 동기 단계에서 끝낸다.
        // 획득을 중계 스레드로 미루면 두 요청이 나란히 통과해 각자 SSE를 연 뒤 패배한 쪽이
        // 계약상 409 JSON 대신 오류로 끝난 스트림을 받는다.
        val lock = relayNoteSharedChatMessageService.acquireLock(principal.userId, noteId)
        // 프록시가 스트림을 버퍼링하면 토큰이 통째로 도착한다 (APP-229).
        response.disableProxyBuffering()
        val emitter = SseEmitter(SSE_TIMEOUT_MS)
        // 타임아웃·전송 오류로 클라이언트가 끊겨도 emitter는 중계 작업을 취소하지 못한다.
        // 신호를 넘겨 중계가 스스로 멈춰야 잠금이 풀리고 executor 스레드도 돌아온다.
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
                        relayNoteSharedChatMessageService.relay(
                            principal.userId,
                            noteId,
                            request.message,
                            lock,
                            cancelled::get,
                            send,
                        )
                    }
                }.onSuccess { emitter.complete() }
                    .onFailure { e ->
                        // 취소는 남기지 않는다 — AgentChatController의 같은 자리 주석 참고.
                        if (!cancelled.get()) log.warn("공유 챗봇 중계 실패: noteId={}, {}", noteId, e.message)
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
        /**
         * 네 값의 역할 분담 (contracts/agent-chat-flow.md "스트림 수명" 행):
         * - emitter 절대 상한(이 값, 30분): 좀비 스트림 방지용 최후 방어선. Spring async timeout은 요청
         *   시작부터의 절대 시간이라 keepalive로 리셋되지 않으므로, 승인 대기 상한(300초)을 충분히
         *   덮는 값이어야 한다. 잠금 TTL(300초)에 묶으면 승인 대기 중 스트림이 먼저 끊긴다.
         * - upstream 유휴 read timeout(60초, AgentChatSseClient): 정상 수명 제어는 이쪽이 한다 —
         *   keepalive(계약상 15초 이하)가 오는 한 승인 대기 중에도 살고, 끊기면 유휴로 판단해 끝낸다.
         * - 잠금 TTL(300초) / 갱신 주기(60초): 스트림이 사는 동안 입력 행마다 갱신되므로 이 축과 독립이다.
         *
         * 이 시각에 emitter가 끊기면 취소 신호가 서고, 중계는 다음 입력 행에서 멈춘 뒤 잠금을 푼다.
         */
        internal const val SSE_TIMEOUT_MS = 30 * 60 * 1000L
    }
}
