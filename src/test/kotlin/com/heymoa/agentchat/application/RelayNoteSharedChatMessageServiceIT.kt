package com.heymoa.agentchat.application

import com.heymoa.agentchat.MemberFixture
import com.heymoa.agentchat.application.exception.ChatLockedException
import com.heymoa.agentchat.application.exception.MeetingNotActiveException
import com.heymoa.agentchat.domain.NoteSharedChatMessageRole
import com.heymoa.agentchat.infra.persistence.NoteSharedChatJpaRepository
import com.heymoa.agentchat.infra.persistence.NoteSharedChatMessageJpaRepository
import com.heymoa.agentchat.saveMemberWithNote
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
        val otherUserId = addMember(f.workspaceId)
        val acquired = CountDownLatch(1)
        val proceed = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(1)
        try {
            val holder = executor.submit(
                Callable {
                    runCatching {
                        lockHandler.acquire(f.userId, f.noteId)
                        acquired.countDown()
                        proceed.await()
                    }
                },
            )
            acquired.await()

            val result = runCatching { service.relay(otherUserId, f.noteId, "질문") { _, _ -> } }
            proceed.countDown()
            holder.get()

            assertThat(result.exceptionOrNull()).isInstanceOf(ChatLockedException::class.java)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `잠금 타임아웃 후에는 다른 유저가 재획득한다`() {
        val f = startActiveMeeting()
        val otherUserId = addMember(f.workspaceId)
        lockHandler.acquire(f.userId, f.noteId)

        // 만료 시각을 과거로 되돌려 타임아웃을 시뮬레이션한다(클라이언트 이탈로 release가 호출되지 않은 상황).
        val chat = requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId))
        chat.acquireLock(f.userId, Instant.now().minusSeconds(1000), 1)
        noteSharedChatJpaRepository.saveAndFlush(chat)

        val reacquired = lockHandler.acquire(otherUserId, f.noteId)

        assertThat(reacquired.lockedByUserId).isEqualTo(otherUserId)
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

    private fun mutateNote(noteId: String, block: (com.heymoa.note.domain.Note) -> Unit) {
        val note = requireNotNull(noteJpaRepository.findByIdOrNull(noteId))
        block(note)
        noteJpaRepository.saveAndFlush(note)
    }

    private fun addMember(workspaceId: String): String {
        val user = userJpaRepository.saveAndFlush(
            User("테스트2", "${UUID.randomUUID()}@example.com", null, workspaceId),
        )
        memberJpaRepository.saveAndFlush(
            WorkspaceMember(workspaceId, requireNotNull(user.id), WorkspaceMemberRole.MEMBER),
        )
        return requireNotNull(user.id)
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
