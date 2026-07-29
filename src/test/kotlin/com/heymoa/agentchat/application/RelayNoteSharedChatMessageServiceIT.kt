package com.heymoa.agentchat.application

import com.heymoa.agentchat.MemberFixture
import com.heymoa.agentchat.addWorkspaceMember
import com.heymoa.agentchat.application.NoteSharedChatLockHandler.Companion.LOCK_TTL_SECONDS
import com.heymoa.agentchat.application.dto.AcquiredNoteSharedChatLock
import com.heymoa.agentchat.application.exception.AgentChatStreamException
import com.heymoa.agentchat.application.exception.ChatLockedException
import com.heymoa.agentchat.application.exception.MeetingNotActiveException
import com.heymoa.agentchat.domain.NoteSharedChatMessageRole
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.persistence.NoteSharedChatJpaRepository
import com.heymoa.agentchat.infra.persistence.NoteSharedChatMessageJpaRepository
import com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository
import com.heymoa.agentchat.saveMemberWithNote
import com.heymoa.analysis.application.EndMeetingService
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.QueueDispatcher
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class RelayNoteSharedChatMessageServiceIT(
    private val service: RelayNoteSharedChatMessageService,
    private val lockHandler: NoteSharedChatLockHandler,
    private val noteSharedChatJpaRepository: NoteSharedChatJpaRepository,
    private val noteSharedChatMessageJpaRepository: NoteSharedChatMessageJpaRepository,
    private val toolApprovalJpaRepository: ToolApprovalJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val appendHandler: AppendNoteSharedChatMessageHandler,
    private val endMeetingService: EndMeetingService,
) : AbstractIntegrationTest() {

    /**
     * MockWebServer의 응답 큐·기록 큐는 클래스 스코프라 테스트 간에 이어진다. 소비되지 않은 잔여가
     * 뒤 테스트의 takeRequest()로 새면 엉뚱한 요청을 검증하게 된다 — 매 테스트 시작 시 비운다.
     */
    @BeforeEach
    fun drainMockServer() {
        server.dispatcher = QueueDispatcher()
        while (server.takeRequest(1, TimeUnit.MILLISECONDS) != null) {
            // 기록 큐가 빌 때까지 버린다.
        }
    }

    @Test
    fun `녹음 전(시작자 없음)이면 MEETING_NOT_ACTIVE 409다`() {
        val f = saveFixture()

        assertThatThrownBy { send(f.userId, f.noteId) }
            .isInstanceOf(MeetingNotActiveException::class.java)
    }

    @Test
    fun `ENDED면 MEETING_NOT_ACTIVE 409다`() {
        val f = startActiveMeeting()
        mutateNote(f.noteId) { it.endMeetingBy(f.userId) }

        assertThatThrownBy { send(f.userId, f.noteId) }
            .isInstanceOf(MeetingNotActiveException::class.java)
    }

    @Test
    fun `동시 전송 시 한쪽만 잠금을 획득하고 나머지는 CHAT_LOCKED다`() {
        val f = startActiveMeeting()
        val otherUserId = addWorkspaceMember(userJpaRepository, memberJpaRepository, f.workspaceId)
        // 잠금을 얻은 한쪽만 dispatch에 도달하므로 응답도 하나만 넣는다 — 남기면 다음 테스트로 샌다.
        server.enqueue(sse("event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"응답1\"}\n\n"))
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures = listOf(f.userId, otherUserId).map { userId ->
                executor.submit(
                    Callable {
                        ready.countDown()
                        start.await()
                        runCatching { send(userId, f.noteId) }
                    },
                )
            }
            ready.await()
            start.countDown()
            val results = futures.map { it.get() }

            assertThat(results.count { it.isSuccess }).isEqualTo(1)
            assertThat(results.count { it.exceptionOrNull() is ChatLockedException }).isEqualTo(1)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `잠금 타임아웃 후에는 다른 유저가 재획득한다`() {
        val f = startActiveMeeting()
        val otherUserId = addWorkspaceMember(userJpaRepository, memberJpaRepository, f.workspaceId)
        lockHandler.acquire(f.userId, f.noteId)

        expireLock(f.noteId, f.userId)

        val reacquired = lockHandler.acquire(otherUserId, f.noteId)

        assertThat(reacquired.lockedByUserId).isEqualTo(otherUserId)
    }

    @Test
    fun `같은 유저의 중복 전송도 CHAT_LOCKED다`() {
        val f = startActiveMeeting()
        lockHandler.acquire(f.userId, f.noteId)

        // 연장을 허용하면 먼저 시작한 스트림의 finally가 두 번째 스트림의 잠금을 지운다.
        // 획득이 동기 단계라야 SSE를 연 뒤가 아니라 409 JSON으로 끊긴다.
        assertThatThrownBy { service.acquireLock(f.userId, f.noteId) }
            .isInstanceOf(ChatLockedException::class.java)
        assertThatThrownBy { send(f.userId, f.noteId) }
            .isInstanceOf(ChatLockedException::class.java)
    }

    @Test
    fun `message_end를 내보내기 전에 잠금이 이미 풀려 있다`() {
        val f = startActiveMeeting()
        server.enqueue(sse("event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"완성 응답\"}\n\n"))
        var lockedWhenTerminalArrived: Boolean? = null

        // 클라이언트가 message_end 직후 바로 다음 메시지를 보내는 상황을 콜백 안에서 재현한다.
        send(f.userId, f.noteId) { _, _ ->
            lockedWhenTerminalArrived =
                requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId)).isLockedAt(Instant.now())
        }
        server.takeRequest()

        assertThat(lockedWhenTerminalArrived).isFalse()
    }

    @Test
    fun `TTL을 넘긴 스트림의 해제는 같은 유저가 재획득한 세대를 지우지 않는다`() {
        val f = startActiveMeeting()
        val acquired = lockHandler.acquire(f.userId, f.noteId)
        val chatId = requireNotNull(acquired.id)
        val staleGeneration = requireNotNull(acquired.lockExpiresAt)
        expireLock(f.noteId, f.userId)
        val reacquired = lockHandler.acquire(f.userId, f.noteId)

        lockHandler.release(chatId, f.userId, staleGeneration)

        val chat = requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId))
        assertThat(chat.lockedByUserId).isEqualTo(f.userId)
        assertThat(chat.lockExpiresAt).isEqualTo(reacquired.lockExpiresAt)
    }

    @Test
    fun `만료 후 재획득한 잠금은 이전 보유자의 지연 해제가 덮어쓰지 않는다`() {
        val f = startActiveMeeting()
        val otherUserId = addWorkspaceMember(userJpaRepository, memberJpaRepository, f.workspaceId)
        val acquired = lockHandler.acquire(f.userId, f.noteId)
        val chatId = requireNotNull(acquired.id)
        // 만료된 잠금의 세대를 그대로 들고 늦게 해제하는 상황 — 세대 대조는 통과하므로 행 락만이 방어선이다.
        val expiredGeneration = expireLock(f.noteId, f.userId)

        // 재획득과 이전 보유자의 지연 해제를 동시에 던진다. 해제가 일반 조회였다면 이전 소유자 상태를 읽고
        // 재획득 커밋을 null로 덮어써(lost update) 잠금이 사라진다.
        val executor = Executors.newFixedThreadPool(2)
        try {
            val start = CountDownLatch(1)
            val ready = CountDownLatch(2)
            val reacquire = executor.submit(
                Callable {
                    ready.countDown()
                    start.await()
                    lockHandler.acquire(otherUserId, f.noteId)
                },
            )
            val lateRelease = executor.submit(
                Callable {
                    ready.countDown()
                    start.await()
                    lockHandler.release(chatId, f.userId, expiredGeneration)
                },
            )
            ready.await()
            start.countDown()
            reacquire.get()
            lateRelease.get()
        } finally {
            executor.shutdownNow()
        }

        val chat = requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId))
        assertThat(chat.lockedByUserId).isEqualTo(otherUserId)
        assertThat(chat.isLockedAt(Instant.now())).isTrue()
    }

    @Test
    fun `갱신은 만료를 미루고 새 세대를 돌려준다`() {
        val f = startActiveMeeting()
        val chatId = requireNotNull(lockHandler.acquire(f.userId, f.noteId).id)
        val aged = ageLock(f.noteId, f.userId)

        val renewed = lockHandler.renew(chatId, f.userId, aged)

        assertThat(renewed).isAfter(aged)
        val chat = requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId))
        assertThat(chat.lockExpiresAt).isEqualTo(renewed)
        // 원래 만료 시각(획득 후 30초 남았던 시점)을 지나서도 잠겨 있다.
        assertThat(chat.isLockedAt(aged.plusSeconds(1))).isTrue()
    }

    @Test
    fun `중계 도중 회의가 끝나면 응답을 기록하지 않는다`() {
        val f = startActiveMeeting()
        val lock = service.acquireLock(f.userId, f.noteId)
        // 잠금을 얻은 뒤 스트림이 도는 사이 시작자가 회의를 종료한 상황.
        // tee 직전 재검증에서 끊기므로 AI를 호출하지 않는다(MockWebServer 응답도 필요 없다).
        mutateNote(f.noteId) { it.endMeetingBy(f.userId) }

        assertThatThrownBy { service.relay(f.userId, f.noteId, "질문", lock, onEvent = { _, _ -> }) }
            .isInstanceOf(MeetingNotActiveException::class.java)

        assertThat(messagesOf(lock.chatId)).isEmpty()
    }

    @Test
    fun `회의 종료와 tee가 동시에 일어나도 부분 저장이 없다`() {
        val f = startActiveMeeting()
        val lock = service.acquireLock(f.userId, f.noteId)
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            // 확인과 저장이 갈라져 있으면 종료 커밋이 그 틈에 끼어 비활성 회의에 메시지가 남는다.
            val tee = executor.submit(
                Callable {
                    ready.countDown()
                    start.await()
                    runCatching {
                        appendHandler.appendWhileMeetingActive(
                            f.userId,
                            f.noteId,
                            lock.chatId,
                            NoteSharedChatMessageRole.USER,
                            f.userId,
                            "질문",
                        )
                    }
                },
            )
            val ender = executor.submit(
                Callable {
                    ready.countDown()
                    start.await()
                    runCatching { endMeetingService(f.userId, f.noteId) }
                },
            )
            ready.await()
            start.countDown()
            val teeResult = tee.get()
            ender.get()

            // 두 트랜잭션은 노트 행 락으로 직렬화되므로 결과가 갈리지 않는다 —
            // tee가 성공했으면 정확히 한 건이 남고, 실패했으면 아무것도 남지 않는다.
            assertThat(messagesOf(lock.chatId)).hasSize(if (teeResult.isSuccess) 1 else 0)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `획득 후 첫 tee 전에 잠금을 잃었으면 중계를 시작하지 않는다`() {
        val f = startActiveMeeting()
        val otherUserId = addWorkspaceMember(userJpaRepository, memberJpaRepository, f.workspaceId)
        val acquired = lockHandler.acquire(f.userId, f.noteId)
        val lock = AcquiredNoteSharedChatLock(
            f.noteId,
            requireNotNull(acquired.id),
            acquired.workspaceId,
            requireNotNull(acquired.lockExpiresAt),
        )
        // 크리덴셜 조회 같은 외부 호출이 TTL을 넘겨 지연된 사이 남이 잠금을 가져간 상황.
        // 스트림 콜백 단계의 갱신 실패는 이 검증이 더 앞에서 끊어 relay 경유로는 재현되지 않는다 —
        // 그쪽 계약은 `내 세대가 아니면 갱신하지 않는다`와 도메인 renewLockBy 테스트가 고정한다.
        expireLock(f.noteId, f.userId)
        lockHandler.acquire(otherUserId, f.noteId)

        assertThatThrownBy { service.relay(f.userId, f.noteId, "질문", lock, onEvent = { _, _ -> }) }
            .isInstanceOf(ChatLockedException::class.java)

        // AI 호출도 tee도 없어야 한다 — MockWebServer에 응답을 넣지 않았으므로 호출했다면 실패한다.
        assertThat(messagesOf(lock.chatId)).isEmpty()
        assertThat(requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId)).lockedByUserId)
            .isEqualTo(otherUserId)
    }

    @Test
    fun `클라이언트가 끊기면 중계를 멈추고 잠금을 푼다`() {
        val f = startActiveMeeting()
        server.enqueue(
            sse(
                "event: token\ndata: {\"delta\":\"안\"}\n\n" +
                    "event: token\ndata: {\"delta\":\"녕\"}\n\n" +
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"안녕하세요\"}\n\n",
            ),
        )
        val lock = service.acquireLock(f.userId, f.noteId)
        // SSE 타임아웃·전송 오류로 emitter가 끊긴 상황. 첫 이벤트 이후 취소 신호가 선다.
        val cancelled = AtomicBoolean(false)
        val delivered = mutableListOf<String>()

        assertThatThrownBy {
            service.relay(f.userId, f.noteId, "질문", lock, cancelled::get) { name, _ ->
                delivered += name
                cancelled.set(true)
            }
        }.isInstanceOf(AgentChatStreamException::class.java)
        server.takeRequest()

        // 취소를 감지한 뒤로는 더 중계하지 않고, ASSISTANT도 저장하지 않는다.
        assertThat(delivered).hasSize(1)
        assertThat(messagesOf(lock.chatId).count { it.first == NoteSharedChatMessageRole.ASSISTANT }).isZero()
        assertThat(requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId)).isLockedAt(Instant.now()))
            .isFalse()
    }

    @Test
    fun `이벤트 없이 comment만 흘러도 취소되면 중계를 멈춘다`() {
        val f = startActiveMeeting()
        // heartbeat comment만 흐르는 스트림. 이름 있는 이벤트가 없어 콜백은 한 번도 호출되지 않는다 —
        // 취소를 입력 행마다 확인하지 않으면 연결과 executor 스레드가 그대로 남는다.
        server.enqueue(sse(": ping\n\n".repeat(50)))
        val lock = service.acquireLock(f.userId, f.noteId)

        assertThatThrownBy {
            service.relay(f.userId, f.noteId, "질문", lock, { true }, onEvent = { _, _ -> })
        }
            .isInstanceOf(AgentChatStreamException::class.java)
            // 메시지까지 단언해야 의미가 있다 — 취소 훅이 없어도 "종료 이벤트 없이 끊김"으로 같은 타입이
            // 나오므로, 취소로 끊겼음을 구분하지 못하면 이 테스트는 훅을 지워도 통과한다.
            .hasMessageContaining("클라이언트 연결이 종료되었습니다")
        server.takeRequest()

        assertThat(requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId)).isLockedAt(Instant.now()))
            .isFalse()
    }

    @Test
    fun `error도 잠금을 푼 뒤에 내보낸다`() {
        val f = startActiveMeeting()
        server.enqueue(sse("event: error\ndata: {\"code\":\"LLM_PROVIDER_ERROR\",\"message\":\"장애\"}\n\n"))
        var lockedWhenTerminalArrived: Boolean? = null

        send(f.userId, f.noteId) { _, _ ->
            lockedWhenTerminalArrived =
                requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId)).isLockedAt(Instant.now())
        }
        server.takeRequest()

        assertThat(lockedWhenTerminalArrived).isFalse()
    }

    @Test
    fun `내 세대가 아니면 갱신하지 않는다`() {
        val f = startActiveMeeting()
        val otherUserId = addWorkspaceMember(userJpaRepository, memberJpaRepository, f.workspaceId)
        val acquired = lockHandler.acquire(otherUserId, f.noteId)
        val chatId = requireNotNull(acquired.id)
        val generation = requireNotNull(acquired.lockExpiresAt)

        // 만료 후 남이 재획득한 잠금을 이전 보유자의 갱신이 연장해버리면 그 유저가 영원히 갇힌다.
        // 실패는 null로 드러나야 한다 — 감추면 잠금을 잃은 중계가 계속 히스토리에 기록한다.
        val renewed = lockHandler.renew(chatId, f.userId, generation)

        assertThat(renewed).isNull()
        val chat = requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId))
        assertThat(chat.lockedByUserId).isEqualTo(otherUserId)
        assertThat(chat.lockExpiresAt).isEqualTo(generation)
    }

    @Test
    fun `늙은 세대로 진입해도 첫 쓰기 전 갱신으로 만료가 밀리고 종료 시 그 세대로 해제한다`() {
        val f = startActiveMeeting()
        server.enqueue(
            sse(
                "event: token\ndata: {\"delta\":\"응\"}\n\n" +
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"응답\"}\n\n",
            ),
        )
        val acquired = lockHandler.acquire(f.userId, f.noteId)
        // 갱신 주기가 지난 잠금으로 진입시킨다. 갱신은 첫 쓰기 직전(무조건 renew)에 일어나고,
        // 그 결과 세대가 now+TTL로 리셋되므로 스트림 도중의 주기 갱신(onLine)은 이 짧은 테스트에서는
        // 스로틀에 걸려 돌지 않는다 — 주기 갱신 자체의 검증은 APP-127(시계 주입) 대상이다.
        val aged = ageLock(f.noteId, f.userId)
        val lock = AcquiredNoteSharedChatLock(f.noteId, requireNotNull(acquired.id), acquired.workspaceId, aged)
        // message_end는 해제 뒤에 나가므로(null) 스트림 중간인 첫 이벤트 시점의 만료를 본다.
        val expiresPerEvent = mutableListOf<Instant?>()

        service.relay(f.userId, f.noteId, "질문", lock) { _, _ ->
            expiresPerEvent += requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId)).lockExpiresAt
        }
        server.takeRequest()

        assertThat(expiresPerEvent.first()).isAfter(aged)
        // 해제가 갱신된 세대를 따라가지 않으면 세대 대조에서 걸려 잠금이 TTL만큼 남는다.
        val chat = requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId))
        assertThat(chat.isLockedAt(Instant.now())).isFalse()
    }

    /**
     * 획득 시각을 되돌려 "갱신 주기가 지났지만 아직 만료 전"인 잠금을 만들고 그 세대를 돌려준다.
     * 갱신 주기(60초)를 실시간으로 기다리지 않고 갱신 경로를 태우기 위한 장치다.
     */
    private fun ageLock(noteId: String, userId: String): Instant {
        val chat = requireNotNull(noteSharedChatJpaRepository.findByNoteId(noteId))
        chat.releaseLock()
        chat.acquireLock(userId, Instant.now().minusSeconds(LOCK_TTL_SECONDS - 30), LOCK_TTL_SECONDS)
        noteSharedChatJpaRepository.saveAndFlush(chat)
        return requireNotNull(chat.lockExpiresAt)
    }

    /**
     * 만료 시각을 과거로 되돌려 타임아웃을 시뮬레이션하고(클라이언트 이탈로 release가 호출되지 않은 상황)
     * 그 만료된 잠금의 세대 식별자를 돌려준다.
     */
    private fun expireLock(noteId: String, userId: String): Instant {
        val chat = requireNotNull(noteSharedChatJpaRepository.findByNoteId(noteId))
        chat.releaseLock()
        chat.acquireLock(userId, Instant.now().minusSeconds(1000), 1)
        noteSharedChatJpaRepository.saveAndFlush(chat)
        return requireNotNull(chat.lockExpiresAt)
    }

    @Test
    fun `message_end 후 잠금을 해제하고 USER·ASSISTANT 메시지를 author와 함께 저장한다`() {
        val f = startActiveMeeting()
        server.enqueue(sse("event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"완성 응답\"}\n\n"))
        val events = mutableListOf<String>()

        send(f.userId, f.noteId) { name, _ -> events.add(name) }
        server.takeRequest()

        assertThat(events).containsExactly("message_end")
        val chat = requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId))
        assertThat(chat.isLockedAt(Instant.now())).isFalse()
        assertThat(messagesOf(requireNotNull(chat.id))).containsExactly(
            Triple(NoteSharedChatMessageRole.USER, f.userId, "질문"),
            Triple(NoteSharedChatMessageRole.ASSISTANT, null, "완성 응답"),
        )
    }

    @Test
    fun `공유 챗봇은 AI 요청에 chatKind=shared를 실어 보낸다`() {
        // 이것이 빠지면 AI가 스키마 기본값 personal로 접수해 도구 없는 note profile을 태운다 —
        // 공유 챗봇에서 이슈 생성이 통째로 불가능해진다 (APP-290).
        val f = startActiveMeeting()
        server.enqueue(sse("event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"응답\"}\n\n"))

        send(f.userId, f.noteId)
        val body = server.takeRequest().body.readUtf8()

        assertThat(body).contains("\"chatKind\":\"shared\"")
    }

    @Test
    fun `error로 끝나면 잠금을 해제하고 assistant 응답은 저장하지 않는다`() {
        val f = startActiveMeeting()
        server.enqueue(sse("event: error\ndata: {\"code\":\"LLM_PROVIDER_ERROR\",\"message\":\"장애\"}\n\n"))

        send(f.userId, f.noteId)
        server.takeRequest()

        val chat = requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId))
        assertThat(chat.isLockedAt(Instant.now())).isFalse()
        assertThat(messagesOf(requireNotNull(chat.id))).containsExactly(
            Triple(NoteSharedChatMessageRole.USER, f.userId, "질문"),
        )
    }

    @Test
    fun `acquire 이후 dispatch 이전에 예외가 나도 잠금을 해제한다`() {
        val f = startActiveMeeting()

        // USER tee 저장(dispatch 이전)이 도메인 검증(공백 메시지 금지)으로 실패하는 경로 — acquire~dispatch
        // 구간이 try 밖이었다면 여기서 잠금이 TTL만큼 유출된다.
        assertThatThrownBy { send(f.userId, f.noteId, "   ") }
            .isInstanceOf(IllegalArgumentException::class.java)

        val chat = requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId))
        assertThat(chat.isLockedAt(Instant.now())).isFalse()
    }

    @Test
    fun `dispatch가 예외를 던져도 잠금을 해제한다`() {
        val f = startActiveMeeting()
        server.enqueue(MockResponse().setResponseCode(500))

        assertThatThrownBy { send(f.userId, f.noteId) }
            .isInstanceOf(AgentChatStreamException::class.java)
        server.takeRequest()

        val chat = requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId))
        assertThat(chat.isLockedAt(Instant.now())).isFalse()
    }

    @Test
    fun `워크스페이스 비멤버는 조회·중계 모두 거부된다`() {
        val f = startActiveMeeting()
        val outsider = saveFixture().userId

        assertThatThrownBy { service.acquireLock(outsider, f.noteId) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
        assertThatThrownBy { send(outsider, f.noteId) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
        assertThat(noteSharedChatJpaRepository.findByNoteId(f.noteId)).isNull()
    }

    @Test
    fun `승인 흐름 — 등록·확정·TOOL tee 2건에 4개 이벤트 모두 passthrough된다`() {
        val f = startActiveMeeting()
        server.enqueue(
            sse(
                "event: tool_approval_request\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4AP1\",\"toolCallId\":\"tc-1\"," +
                    "\"tool\":\"linear.create_issue\"," +
                    "\"summary\":\"Linear 이슈 생성\"}\n\n" +
                    "event: tool_approval_resolved\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4AP1\",\"decision\":\"APPROVED\"}\n\n" +
                    "event: tool_call_result\ndata: {\"toolCallId\":\"tc-1\",\"status\":\"success\"," +
                    "\"summary\":\"APP-12 생성됨\",\"url\":\"https://linear.app/i/APP-12\"}\n\n" +
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"완료\"}\n\n",
            ),
        )
        val events = mutableListOf<String>()
        var statusAtRequest: ToolApprovalStatus? = null

        send(f.userId, f.noteId) { name, _ ->
            events += name
            // 등록(tee 아님)은 passthrough보다 먼저다 — request가 나가는 시점에 이미 PENDING row가 있다.
            if (name == "tool_approval_request") {
                statusAtRequest = toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP1")?.status
            }
        }
        server.takeRequest()

        assertThat(events)
            .containsExactly("tool_approval_request", "tool_approval_resolved", "tool_call_result", "message_end")
        assertThat(statusAtRequest).isEqualTo(ToolApprovalStatus.PENDING)
        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP1")).status)
            .isEqualTo(ToolApprovalStatus.APPROVED)
        val chatId = requireNotNull(requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId)).id)
        assertThat(messagesOf(chatId).map { it.first }).containsExactly(
            NoteSharedChatMessageRole.USER,
            NoteSharedChatMessageRole.TOOL,
            NoteSharedChatMessageRole.TOOL,
            NoteSharedChatMessageRole.ASSISTANT,
        )
        val tools = toolMessagesOf(chatId)
        assertThat(tools[0]).containsExactly(
            "테스트님이 승인 → Linear 이슈 생성",
            "linear.create_issue",
            "APPROVED",
            null,
            null,
        )
        assertThat(tools[1]).containsExactly(
            "APP-12 생성됨",
            "linear.create_issue",
            null,
            "success",
            "https://linear.app/i/APP-12",
        )
    }

    @Test
    fun `중계 도중 회의가 끝나도 TOOL tee는 저장되고 ASSISTANT tee만 거부된다`() {
        // TOOL 메시지는 승인·도구 실행이라는 이미 일어난 사실의 기록이라 회의 ACTIVE 게이트를 타지
        // 않는다 — 게이트를 태우면 외부 시스템은 바뀌었는데 히스토리엔 아무 흔적이 없게 된다.
        // 반대로 USER·ASSISTANT는 새 입력·응답이라 게이트를 그대로 유지한다.
        val f = startActiveMeeting()
        server.enqueue(
            sse(
                "event: tool_approval_request\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4AP1\",\"toolCallId\":\"tc-1\"," +
                    "\"tool\":\"linear.create_issue\"," +
                    "\"summary\":\"Linear 이슈 생성\"}\n\n" +
                    "event: tool_approval_resolved\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4AP1\",\"decision\":\"APPROVED\"}\n\n" +
                    "event: tool_call_result\ndata: {\"toolCallId\":\"tc-1\",\"status\":\"success\"," +
                    "\"summary\":\"APP-12 생성됨\"}\n\n" +
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"완료\"}\n\n",
            ),
        )
        val lock = service.acquireLock(f.userId, f.noteId)

        assertThatThrownBy {
            // USER tee 직후, TOOL tee 두 건 직전에 시작자가 회의를 종료한 상황.
            service.relay(f.userId, f.noteId, "질문", lock) { name, _ ->
                if (name == "tool_approval_request") mutateNote(f.noteId) { it.endMeetingBy(f.userId) }
            }
        }.isInstanceOf(MeetingNotActiveException::class.java)
        server.takeRequest()

        assertThat(messagesOf(lock.chatId).map { it.first }).containsExactly(
            NoteSharedChatMessageRole.USER,
            NoteSharedChatMessageRole.TOOL,
            NoteSharedChatMessageRole.TOOL,
        )
        assertThat(toolMessagesOf(lock.chatId).map { it[1] })
            .containsExactly("linear.create_issue", "linear.create_issue")
    }

    @Test
    fun `조회 도구는 승인 없이 tool_call_start의 tool로 result가 귀속되고, 승인 도구와 섞여도 각자 귀속된다`() {
        val f = startActiveMeeting()
        server.enqueue(
            sse(
                "event: tool_call_start\n" +
                    "data: {\"toolCallId\":\"tc-read\",\"tool\":\"linear.list_issues\"}\n\n" +
                    "event: tool_call_result\n" +
                    "data: {\"toolCallId\":\"tc-read\",\"status\":\"success\",\"summary\":\"이슈 3건 조회됨\"}\n\n" +
                    "event: tool_approval_request\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4AP1\",\"toolCallId\":\"tc-write\"," +
                    "\"tool\":\"linear.create_issue\"," +
                    "\"summary\":\"Linear 이슈 생성\"}\n\n" +
                    "event: tool_approval_resolved\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4AP1\",\"decision\":\"APPROVED\"}\n\n" +
                    "event: tool_call_result\n" +
                    "data: {\"toolCallId\":\"tc-write\",\"status\":\"success\",\"summary\":\"APP-12 생성됨\"}\n\n" +
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"완료\"}\n\n",
            ),
        )

        send(f.userId, f.noteId)
        server.takeRequest()

        // 조회 도구(linear.list_issues)는 승인 row를 만들지 않는다 — 0K9GVJT2C4AP1만 남는다.
        assertThat(toolApprovalJpaRepository.findAll().map { it.id }).containsExactly("0K9GVJT2C4AP1")
        val chatId = requireNotNull(requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId)).id)
        val tools = toolMessagesOf(chatId).map { it.subList(0, 4) }
        assertThat(tools).containsExactly(
            listOf("이슈 3건 조회됨", "linear.list_issues", null, "success"),
            listOf("테스트님이 승인 → Linear 이슈 생성", "linear.create_issue", "APPROVED", null),
            listOf("APP-12 생성됨", "linear.create_issue", null, "success"),
        )
    }

    @Test
    fun `거절되면 result 없이 REJECTED tee 1건만 남는다`() {
        val f = startActiveMeeting()
        server.enqueue(
            sse(
                "event: tool_approval_request\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4AP1\",\"toolCallId\":\"tc-1\"," +
                    "\"tool\":\"linear.create_issue\"," +
                    "\"summary\":\"Linear 이슈 생성\"}\n\n" +
                    "event: tool_approval_resolved\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4AP1\",\"decision\":\"REJECTED\"}\n\n" +
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"거절 반영\"}\n\n",
            ),
        )

        send(f.userId, f.noteId)
        server.takeRequest()

        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP1")).status)
            .isEqualTo(ToolApprovalStatus.REJECTED)
        val chatId = requireNotNull(requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId)).id)
        val tools = toolMessagesOf(chatId)
        assertThat(tools).hasSize(1)
        assertThat(tools[0]).containsExactly(
            "테스트님이 거절 → Linear 이슈 생성",
            "linear.create_issue",
            "REJECTED",
            null,
            null,
        )
    }

    @Test
    fun `resolved 없이 스트림이 끝나면 잔존 PENDING이 EXPIRED된다`() {
        val f = startActiveMeeting()
        server.enqueue(
            sse(
                "event: tool_approval_request\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4AP1\",\"toolCallId\":\"tc-1\"," +
                    "\"tool\":\"linear.create_issue\"}\n\n" +
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"응답\"}\n\n",
            ),
        )

        send(f.userId, f.noteId)
        server.takeRequest()

        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4AP1")).status)
            .isEqualTo(ToolApprovalStatus.EXPIRED)
    }

    @Test
    fun `스트림이 끝나도 이 스트림이 등록하지 않은 승인은 PENDING으로 남는다`() {
        // 개인 챗봇과 대칭 — 만료 대상은 chatId 전체가 아니라 이 스트림이 등록한 승인뿐이다.
        val f = startActiveMeeting()
        val chatId = requireNotNull(lockHandler.findOrCreateFor(f.userId, f.noteId).id)
        toolApprovalJpaRepository.saveAndFlush(
            ToolApproval.create("0K9GVJT2C4APN", chatId, f.userId, "linear.create_issue", null),
        )
        server.enqueue(
            sse(
                "event: tool_approval_request\n" +
                    "data: {\"approvalId\":\"0K9GVJT2C4APM\",\"toolCallId\":\"tc-1\"," +
                    "\"tool\":\"linear.create_issue\"}\n\n" +
                    "event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"응답\"}\n\n",
            ),
        )

        send(f.userId, f.noteId)
        server.takeRequest()

        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4APM")).status)
            .isEqualTo(ToolApprovalStatus.EXPIRED)
        assertThat(requireNotNull(toolApprovalJpaRepository.findByIdOrNull("0K9GVJT2C4APN")).status)
            .isEqualTo(ToolApprovalStatus.PENDING)
    }

    /** 컨트롤러와 같은 순서 — 잠금 획득은 동기 단계에서 끝내고 획득 결과를 중계에 넘긴다. */
    private fun send(
        userId: String,
        noteId: String,
        message: String = "질문",
        onEvent: (String, String) -> Unit = { _, _ -> },
    ) = service.relay(userId, noteId, message, service.acquireLock(userId, noteId), onEvent = onEvent)

    private fun saveFixture() = saveMemberWithNote(
        workspaceJpaRepository,
        userJpaRepository,
        memberJpaRepository,
        projectJpaRepository,
        noteJpaRepository,
    )

    private fun startActiveMeeting(): MemberFixture {
        val f = saveFixture()
        mutateNote(f.noteId) { it.startMeetingBy(f.userId) }
        return f
    }

    private fun mutateNote(noteId: String, block: (Note) -> Unit) {
        val note = requireNotNull(noteJpaRepository.findByIdOrNull(noteId))
        block(note)
        noteJpaRepository.saveAndFlush(note)
    }

    private fun messagesOf(chatId: String): List<Triple<NoteSharedChatMessageRole, String?, String>> =
        noteSharedChatMessageJpaRepository.findAll()
            .filter { it.chatId == chatId }
            .sortedWith(compareBy({ it.createdAt }, { it.id }))
            .map { Triple(it.role, it.authorUserId, it.content) }

    /** TOOL 메시지의 (content, toolName, toolDecision, toolStatus, toolUrl)을 저장 순서대로. */
    private fun toolMessagesOf(chatId: String): List<List<String?>> = noteSharedChatMessageJpaRepository.findAll()
        .filter { it.chatId == chatId && it.role == NoteSharedChatMessageRole.TOOL }
        .sortedWith(compareBy({ it.createdAt }, { it.id }))
        .map { listOf(it.content, it.toolName, it.toolDecision, it.toolStatus, it.toolUrl) }

    private fun sse(body: String): MockResponse =
        MockResponse().setHeader("Content-Type", "text/event-stream").setBody(body)

    companion object {
        private val server = MockWebServer().apply { start() }

        @JvmStatic
        @DynamicPropertySource
        fun aiEndpoint(registry: DynamicPropertyRegistry) {
            registry.add("analysis.ai.base-url") { server.url("/").toString() }
        }

        @JvmStatic
        @AfterAll
        fun shutdown() {
            server.shutdown()
        }
    }
}
