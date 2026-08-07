package com.heymoa.agentchat.application

import com.heymoa.agentchat.application.NoteSharedChatLockHandler.Companion.LOCK_RENEW_INTERVAL_SECONDS
import com.heymoa.agentchat.application.NoteSharedChatLockHandler.Companion.LOCK_TTL_SECONDS
import com.heymoa.agentchat.application.dto.AcquiredNoteSharedChatLock
import com.heymoa.agentchat.application.exception.AgentChatStreamException
import com.heymoa.agentchat.application.exception.ChatLockedException
import com.heymoa.agentchat.domain.AgentChatScope
import com.heymoa.agentchat.domain.NoteSharedChatMessageRole
import com.heymoa.agentchat.infra.AgentChatMetrics
import com.heymoa.note.application.event.NoteChatLockEvent
import com.heymoa.note.application.event.NoteChatStreamEvent
import com.heymoa.note.application.event.NoteTopicEvent
import com.heymoa.user.application.UserNameHandler
import org.slf4j.LoggerFactory
import org.springframework.context.ApplicationEventPublisher
import org.springframework.stereotype.Service
import java.time.Duration
import java.time.Instant

/**
 * 노트 공유 챗봇 메시지 중계: 입력 잠금 획득(동기) → USER tee → AI SSE passthrough →
 * 정상 종료 시 ASSISTANT tee, 항상(성공/error/예외) 잠금 해제.
 */
@Service
class RelayNoteSharedChatMessageService(
    private val noteSharedChatLockHandler: NoteSharedChatLockHandler,
    private val userNameHandler: UserNameHandler,
    private val toolCredentialsHandler: ToolCredentialsHandler,
    private val appendNoteSharedChatMessageHandler: AppendNoteSharedChatMessageHandler,
    private val toolApprovalEventHandler: ToolApprovalEventHandler,
    private val dispatchAgentChatHandler: DispatchAgentChatHandler,
    private val eventPublisher: ApplicationEventPublisher,
    private val metrics: AgentChatMetrics,
) {
    private val log = LoggerFactory.getLogger(javaClass)

    /**
     * 스트림을 열기 전 동기 단계에서 게이트를 모두 통과시킨다 — 멤버십(404) + 회의 ACTIVE(409) +
     * 잠금 획득(409). 선검사만 하고 획득을 중계 스레드로 미루면 두 요청이 나란히 선검사를 통과해
     * 각자 SSE를 연 뒤 패배한 쪽이 계약상 409 JSON 대신 오류로 끝난 스트림을 받는다.
     */
    fun acquireLock(userId: String, noteId: String): AcquiredNoteSharedChatLock {
        val chat = noteSharedChatLockHandler.acquire(userId, noteId)
        val lock = AcquiredNoteSharedChatLock(
            noteId = noteId,
            chatId = requireNotNull(chat.id),
            workspaceId = chat.workspaceId,
            generation = requireNotNull(chat.lockExpiresAt),
        )
        publish(NoteChatLockEvent(noteId, lock.chatId, userId))
        return lock
    }

    /** 획득만 하고 중계를 시작하지 못한 경우(executor 거부)용 해제. 안 풀면 TTL만큼 노트가 잠긴다. */
    fun releaseLock(userId: String, lock: AcquiredNoteSharedChatLock) {
        if (noteSharedChatLockHandler.release(lock.chatId, userId, lock.generation)) {
            publish(NoteChatLockEvent(lock.noteId, lock.chatId, null))
        }
    }

    fun relay(
        userId: String,
        noteId: String,
        message: String,
        lock: AcquiredNoteSharedChatLock,
        isCancelled: () -> Boolean = { false },
        onEvent: (String, String) -> Unit,
    ) {
        // 갱신하면 세대가 바뀌므로 해제에 쓸 값도 따라 움직여야 한다 — 고정하면 스트림이 끝나도 안 풀린다.
        var generation = lock.generation
        // 개인 챗봇과 대칭 — 이 스트림이 등록한 승인만 만료 대상이다(chatId 전체 만료 금지).
        val registeredApprovalIds = mutableSetOf<String>()
        var lockReleasePublished = false
        val startedAt = System.nanoTime()
        var eventCount = 0
        // 개인 챗봇과 같은 이유로 실패를 기본값으로 둔다 — RelayAgentChatMessageService 주석 참고.
        var outcome = AgentChatMetrics.OUTCOME_FAILED
        var failure: Exception? = null

        try {
            val requestedBy = userNameHandler.requireName(userId)
            val credentials = toolCredentialsHandler.buildForWorkspace(lock.workspaceId)
            // 획득 이후 여기까지 외부 호출(크리덴셜 OAuth 갱신 등)이 TTL을 넘겨 지연되면 그 사이
            // 다른 요청이 잠금을 가져갔을 수 있다. 첫 쓰기 전에 세대를 확인하고 만료도 리셋한다.
            generation = noteSharedChatLockHandler.renew(lock.chatId, userId, generation)
                ?: throw ChatLockedException(LOCK_LOST_MESSAGE)

            // 회의가 끝났을 수도 있다. 확인과 저장은 한 트랜잭션이라야 그 사이에 커밋된 종료를 놓치지 않는다.
            appendNoteSharedChatMessageHandler.appendWhileMeetingActive(
                userId,
                noteId,
                lock.chatId,
                NoteSharedChatMessageRole.USER,
                userId,
                message,
            )

            // 스트림 스코프 toolCallId→tool 맵. tool_call_result는 toolCallId로만 시작 이벤트와
            // 짝을 이루므로(tool_call_start 또는 tool_approval_request) result tee의 toolName은
            // 이 맵에서 조회한다 — approval row의 "최신 1건" 추정은 조회 도구·다중 도구에서 틀린다.
            val toolCallIdToTool = mutableMapOf<String, String>()
            var terminalEvent: Pair<String, String>? = null
            val finalContent = dispatchAgentChatHandler.stream(
                lock.chatId,
                AgentChatScope.NOTE,
                lock.workspaceId,
                noteId,
                requestedBy,
                message,
                credentials.credentials,
                // 취소 확인과 잠금 갱신은 SSE 입력 행마다 한다. 이벤트 콜백에만 걸면 comment(`: ping`)만
                // 흐르는 스트림에서 연결·스레드가 남고 잠금도 갱신되지 않아 TTL이 지나면 남에게 넘어간다.
                // onLine은 SSE 클라이언트의 raw 행 루프에서 호출되므로(terminal 콜백의 runCatching과
                // 달리) 여기서 던진 예외는 그대로 전파돼 중계를 끊는다.
                onLine = {
                    if (isCancelled()) {
                        // 취소 판정은 여기서만 한다 — RelayAgentChatMessageService의 같은 자리 주석 참고.
                        // 여기서 갈라야 잠금 상실(ChatLockedException)이 취소로 둔갑하지 않는다.
                        outcome = AgentChatMetrics.OUTCOME_CANCELLED
                        throw AgentChatStreamException("클라이언트 연결이 종료되었습니다.")
                    }
                    generation = renewIfDue(lock.chatId, userId, generation)
                        ?: throw ChatLockedException(LOCK_LOST_MESSAGE)
                },
            ) { name, data ->
                eventCount++
                if (name in ToolApprovalEventHandler.TOOL_CALL_ID_SOURCE_EVENTS) {
                    toolApprovalEventHandler.extractToolCallId(name, data)
                        ?.let { (toolCallId, tool) -> toolCallIdToTool[toolCallId] = tool }
                }
                // 승인 3종은 등록·확정·TOOL tee를 태우되 passthrough도 유지한다(터미널 아님 —
                // 아래에서 즉시 onEvent로 나간다). TOOL tee는 USER·ASSISTANT와 달리 회의 ACTIVE
                // 게이트를 타지 않는다 — 이미 실행된 도구의 사실 기록이라 회의 상태에 종속되지 않는다
                // (AppendNoteSharedChatMessageHandler.appendTool 주석).
                if (name in ToolApprovalEventHandler.APPROVAL_EVENTS) {
                    toolApprovalEventHandler.handle(lock.chatId, userId, requestedBy, name, data, toolCallIdToTool) {
                            content,
                            toolName,
                            decision,
                            status,
                            url,
                        ->
                        appendNoteSharedChatMessageHandler.appendTool(
                            lock.chatId,
                            content,
                            toolName,
                            decision,
                            status,
                            url,
                        )
                    }?.let { registeredApprovalIds += it }
                }
                // 종료 이벤트는 보류했다가 잠금을 푼 뒤 내보낸다 — 먼저 보내면 클라이언트의
                // 즉시 재전송이 아직 남아 있는 잠금에 걸린다. error도 terminal이라 같이 다룬다.
                if (name in TERMINAL_EVENTS) {
                    terminalEvent = name to data
                } else {
                    if (name == TOKEN_EVENT) publish(NoteChatStreamEvent(noteId, name, data))
                    onEvent(name, data)
                }
            }
            // 스트림이 도는 동안 시작자가 회의를 종료·일시정지했으면 응답을 기록하지 않는다.
            // 여기서 끊기면 보류 중인 종료 이벤트 대신 오류가 나가 web이 재시도 UX로 처리한다.
            if (finalContent != null) {
                appendNoteSharedChatMessageHandler.appendWhileMeetingActive(
                    userId,
                    noteId,
                    lock.chatId,
                    NoteSharedChatMessageRole.ASSISTANT,
                    null,
                    finalContent,
                )
            }
            // 종료 이벤트보다 먼저 해제한다 — 뒤로 미루면 클라이언트가 message_end 직후 보낸
            // 다음 메시지가 아직 남아 있는 잠금에 걸려 간헐적으로 CHAT_LOCKED가 된다.
            lockReleasePublished = noteSharedChatLockHandler.release(lock.chatId, userId, generation)
            if (lockReleasePublished) publish(NoteChatLockEvent(noteId, lock.chatId, null))
            terminalEvent?.let { (name, data) ->
                if (name == MESSAGE_END_EVENT) publish(NoteChatStreamEvent(noteId, name, data))
                onEvent(name, data)
            }
            // finalContent가 null인 것은 AI가 error 이벤트로 끝냈다는 뜻이다(중계 자체는 정상).
            outcome = if (finalContent != null) {
                AgentChatMetrics.OUTCOME_COMPLETED
            } else {
                AgentChatMetrics.OUTCOME_UPSTREAM_ERROR
            }
        } catch (exception: Exception) {
            // 실패의 정체를 finally가 알 수 있게 잡아 두고 그대로 다시 던진다. 흐름은 바꾸지 않는다.
            failure = exception
            throw exception
        } finally {
            // 실패 경로용 안전망. 위에서 이미 풀었다면 세대가 달라져 no-op이다.
            if (!lockReleasePublished && noteSharedChatLockHandler.release(lock.chatId, userId, generation)) {
                publish(NoteChatLockEvent(noteId, lock.chatId, null))
            }
            // 잠금 해제 뒤 이 스트림의 잔존 PENDING 승인 정리 — 스트림이 끝나면 승인은 더 진행될 수 없다.
            // M2: 여기서 던지면 원래 흐름(정상 종료든 위에서 발생한 예외든)을 삼키므로 감싼다.
            runCatching { toolApprovalEventHandler.expirePending(registeredApprovalIds) }
                .onSuccess { metrics.approvalExpired(AgentChatMetrics.EXPIRY_SOURCE_STREAM, it) }
                .onFailure { log.warn("잔존 PENDING 승인 정리 실패: chatId={}", lock.chatId, it) }
            val elapsed = Duration.ofNanos(System.nanoTime() - startedAt)
            metrics.relayFinished(AgentChatScope.NOTE, outcome, elapsed)
            // 성공도 남긴다 — RelayAgentChatMessageService와 같은 이유다. noteId를 함께 남기는 것은
            // 공유 챗봇의 잠금이 노트 단위라, 챗 하나가 아니라 그 노트가 막혔는지를 봐야 하기 때문이다.
            if (outcome == AgentChatMetrics.OUTCOME_FAILED) {
                log.warn(
                    "공유 챗봇 중계 실패: noteId={}, chatId={}, durationMs={}, eventCount={}, reason={}",
                    noteId,
                    lock.chatId,
                    elapsed.toMillis(),
                    eventCount,
                    failure?.message,
                )
            } else {
                log.info(
                    "공유 챗봇 중계 종료: noteId={}, chatId={}, outcome={}, durationMs={}, eventCount={}",
                    noteId,
                    lock.chatId,
                    outcome,
                    elapsed.toMillis(),
                    eventCount,
                )
            }
        }
    }

    /**
     * TTL(300초)보다 오래 흐르는 스트림은 잠금이 만료돼 다른 유저가 획득하고, 두 중계가 같은 챗에
     * 동시에 기록하게 된다. 그래서 스트림이 살아 있는 동안 만료를 미룬다.
     * 이벤트마다 쓰지 않도록 마지막 갱신 시각(= 세대 - TTL)부터 갱신 주기가 지났을 때만 갱신한다.
     */
    private fun renewIfDue(chatId: String, userId: String, generation: Instant): Instant? {
        val renewAt = generation.minusSeconds(LOCK_TTL_SECONDS - LOCK_RENEW_INTERVAL_SECONDS)
        if (renewAt.isAfter(Instant.now())) return generation
        return noteSharedChatLockHandler.renew(chatId, userId, generation)
    }

    private fun publish(event: NoteTopicEvent) {
        runCatching { eventPublisher.publishEvent(event) }
            .onFailure { log.warn("노트 공유챗 토픽 이벤트 발행 실패: noteId={}", event.noteId, it) }
    }

    companion object {
        private const val TOKEN_EVENT = "token"
        private const val MESSAGE_END_EVENT = "message_end"
        private val TERMINAL_EVENTS = setOf(MESSAGE_END_EVENT, "error")
        private const val LOCK_LOST_MESSAGE = "입력 잠금이 만료되어 다른 멤버에게 넘어갔습니다."
    }
}
