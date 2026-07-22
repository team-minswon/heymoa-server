package com.heymoa.agentchat.application

import com.heymoa.agentchat.MemberFixture
import com.heymoa.agentchat.addWorkspaceMember
import com.heymoa.agentchat.application.exception.AgentChatStreamException
import com.heymoa.agentchat.application.exception.ChatLockedException
import com.heymoa.agentchat.application.exception.MeetingNotActiveException
import com.heymoa.agentchat.domain.NoteSharedChatMessageRole
import com.heymoa.agentchat.infra.persistence.NoteSharedChatJpaRepository
import com.heymoa.agentchat.infra.persistence.NoteSharedChatMessageJpaRepository
import com.heymoa.agentchat.saveMemberWithNote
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
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterAll
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import org.springframework.test.context.DynamicPropertyRegistry
import org.springframework.test.context.DynamicPropertySource
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class RelayNoteSharedChatMessageServiceIT(
    private val service: RelayNoteSharedChatMessageService,
    private val lockHandler: NoteSharedChatLockHandler,
    private val noteSharedChatJpaRepository: NoteSharedChatJpaRepository,
    private val noteSharedChatMessageJpaRepository: NoteSharedChatMessageJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
) : AbstractIntegrationTest() {

    @Test
    fun `녹음 전(시작자 없음)이면 MEETING_NOT_ACTIVE 409다`() {
        val f = saveFixture()

        assertThatThrownBy { service.requireSendable(f.userId, f.noteId) }
            .isInstanceOf(MeetingNotActiveException::class.java)
        assertThatThrownBy { service.relay(f.userId, f.noteId, "질문") { _, _ -> } }
            .isInstanceOf(MeetingNotActiveException::class.java)
    }

    @Test
    fun `PAUSED면 MEETING_NOT_ACTIVE 409다`() {
        val f = startActiveMeeting()
        mutateNote(f.noteId) { it.pauseMeeting(f.userId) }

        assertThatThrownBy { service.requireSendable(f.userId, f.noteId) }
            .isInstanceOf(MeetingNotActiveException::class.java)
        assertThatThrownBy { service.relay(f.userId, f.noteId, "질문") { _, _ -> } }
            .isInstanceOf(MeetingNotActiveException::class.java)
    }

    @Test
    fun `ENDED면 MEETING_NOT_ACTIVE 409다`() {
        val f = startActiveMeeting()
        mutateNote(f.noteId) { it.endMeetingBy(f.userId) }

        assertThatThrownBy { service.requireSendable(f.userId, f.noteId) }
            .isInstanceOf(MeetingNotActiveException::class.java)
        assertThatThrownBy { service.relay(f.userId, f.noteId, "질문") { _, _ -> } }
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
                        runCatching { service.relay(userId, f.noteId, "질문") { _, _ -> } }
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
        // 선검사도 같은 판정이라야 SSE를 연 뒤가 아니라 409 JSON으로 끊긴다.
        assertThatThrownBy { service.requireSendable(f.userId, f.noteId) }
            .isInstanceOf(ChatLockedException::class.java)
        assertThatThrownBy { service.relay(f.userId, f.noteId, "질문") { _, _ -> } }
            .isInstanceOf(ChatLockedException::class.java)
    }

    @Test
    fun `message_end를 내보내기 전에 잠금이 이미 풀려 있다`() {
        val f = startActiveMeeting()
        server.enqueue(sse("event: message_end\ndata: {\"messageId\":\"m1\",\"content\":\"완성 응답\"}\n\n"))
        var lockedWhenTerminalArrived: Boolean? = null

        // 클라이언트가 message_end 직후 바로 다음 메시지를 보내는 상황을 콜백 안에서 재현한다.
        service.relay(f.userId, f.noteId, "질문") { _, _ ->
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

        service.relay(f.userId, f.noteId, "질문") { name, _ -> events.add(name) }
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
    fun `error로 끝나면 잠금을 해제하고 assistant 응답은 저장하지 않는다`() {
        val f = startActiveMeeting()
        server.enqueue(sse("event: error\ndata: {\"code\":\"LLM_PROVIDER_ERROR\",\"message\":\"장애\"}\n\n"))

        service.relay(f.userId, f.noteId, "질문") { _, _ -> }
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
        assertThatThrownBy { service.relay(f.userId, f.noteId, "   ") { _, _ -> } }
            .isInstanceOf(IllegalArgumentException::class.java)

        val chat = requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId))
        assertThat(chat.isLockedAt(Instant.now())).isFalse()
    }

    @Test
    fun `dispatch가 예외를 던져도 잠금을 해제한다`() {
        val f = startActiveMeeting()
        server.enqueue(MockResponse().setResponseCode(500))

        assertThatThrownBy { service.relay(f.userId, f.noteId, "질문") { _, _ -> } }
            .isInstanceOf(AgentChatStreamException::class.java)
        server.takeRequest()

        val chat = requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId))
        assertThat(chat.isLockedAt(Instant.now())).isFalse()
    }

    @Test
    fun `워크스페이스 비멤버는 조회·중계 모두 거부된다`() {
        val f = startActiveMeeting()
        val outsider = saveFixture().userId

        assertThatThrownBy { service.requireSendable(outsider, f.noteId) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
        assertThatThrownBy { service.relay(outsider, f.noteId, "질문") { _, _ -> } }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
        assertThat(noteSharedChatJpaRepository.findByNoteId(f.noteId)).isNull()
    }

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
