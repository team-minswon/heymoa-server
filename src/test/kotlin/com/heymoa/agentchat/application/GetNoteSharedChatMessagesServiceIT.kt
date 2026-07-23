package com.heymoa.agentchat.application

import com.heymoa.agentchat.addWorkspaceMember
import com.heymoa.agentchat.domain.NoteSharedChatMessage
import com.heymoa.agentchat.domain.NoteSharedChatMessageRole
import com.heymoa.agentchat.domain.ToolApproval
import com.heymoa.agentchat.domain.ToolApprovalStatus
import com.heymoa.agentchat.infra.persistence.NoteSharedChatJpaRepository
import com.heymoa.agentchat.infra.persistence.NoteSharedChatMessageJpaRepository
import com.heymoa.agentchat.infra.persistence.ToolApprovalJpaRepository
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
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.data.repository.findByIdOrNull
import org.springframework.jdbc.core.JdbcTemplate
import java.sql.Timestamp
import java.time.Instant
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

class GetNoteSharedChatMessagesServiceIT(
    private val service: GetNoteSharedChatMessagesService,
    private val lockHandler: NoteSharedChatLockHandler,
    private val noteSharedChatJpaRepository: NoteSharedChatJpaRepository,
    private val noteSharedChatMessageJpaRepository: NoteSharedChatMessageJpaRepository,
    private val toolApprovalJpaRepository: ToolApprovalJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val jdbcTemplate: JdbcTemplate,
) : AbstractIntegrationTest() {
    @Test
    fun `챗이 없으면 생성하고 빈 히스토리를 반환한다`() {
        val f = fixture()

        val result = service(f.userId, f.noteId)

        val chat = requireNotNull(noteSharedChatJpaRepository.findByNoteId(f.noteId))
        assertThat(result.chatId).isEqualTo(chat.id)
        assertThat(chat.workspaceId).isEqualTo(f.workspaceId)
        assertThat(result.locked).isFalse()
        assertThat(result.lockedBy).isNull()
        assertThat(result.messages).isEmpty()
    }

    @Test
    fun `재조회해도 같은 챗을 반환한다`() {
        val f = fixture()

        val first = service(f.userId, f.noteId)
        val second = service(f.userId, f.noteId)

        assertThat(second.chatId).isEqualTo(first.chatId)
        assertThat(noteSharedChatJpaRepository.findAll().count { it.noteId == f.noteId }).isEqualTo(1)
    }

    @Test
    fun `두 멤버가 동시에 첫 조회를 해도 챗은 하나만 생성된다`() {
        // 이 조회가 write 트랜잭션 + 조건부 노트 행 락인 유일한 이유 — 회의 시작 직후 동시 첫 조회에서
        // uq_note_shared_chats_note 위반이 나면 안 된다.
        val f = fixture()
        val otherUserId = addWorkspaceMember(userJpaRepository, memberJpaRepository, f.workspaceId)
        val ready = CountDownLatch(2)
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures = listOf(f.userId, otherUserId).map { userId ->
                executor.submit(
                    Callable {
                        ready.countDown()
                        start.await()
                        service(userId, f.noteId)
                    },
                )
            }
            ready.await()
            start.countDown()
            val chatIds = futures.map { it.get().chatId }

            assertThat(chatIds.distinct()).hasSize(1)
            assertThat(noteSharedChatJpaRepository.findAll().count { it.noteId == f.noteId }).isEqualTo(1)
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun `USER 메시지는 작성자 이름과 함께 시간순으로 반환한다`() {
        val f = fixture()
        val chatId = service(f.userId, f.noteId).chatId
        saveMessage(chatId, NoteSharedChatMessageRole.USER, f.userId, "질문")
        saveMessage(chatId, NoteSharedChatMessageRole.ASSISTANT, null, "답변")

        val messages = service(f.userId, f.noteId).messages

        assertThat(messages).hasSize(2)
        assertThat(messages[0].role).isEqualTo(NoteSharedChatMessageRole.USER)
        assertThat(messages[0].authorName).isEqualTo("테스트")
        assertThat(messages[0].content).isEqualTo("질문")
        assertThat(messages[1].role).isEqualTo(NoteSharedChatMessageRole.ASSISTANT)
        assertThat(messages[1].authorName).isNull()
    }

    @Test
    fun `TOOL 메시지는 toolEvent와 함께 조회된다`() {
        val f = fixture()
        val chatId = service(f.userId, f.noteId).chatId
        noteSharedChatMessageJpaRepository.saveAndFlush(
            NoteSharedChatMessage.createTool(
                chatId,
                "Linear APP-123 생성",
                "linear.create_issue",
                null,
                "success",
                "https://linear.app/heymoa/issue/APP-123",
            ),
        )

        val message = service(f.userId, f.noteId).messages.single()

        assertThat(message.role).isEqualTo(NoteSharedChatMessageRole.TOOL)
        assertThat(message.authorName).isNull()
        val toolEvent = requireNotNull(message.toolEvent)
        assertThat(toolEvent.tool).isEqualTo("linear.create_issue")
        assertThat(toolEvent.decision).isNull()
        assertThat(toolEvent.status).isEqualTo("success")
        assertThat(toolEvent.url).isEqualTo("https://linear.app/heymoa/issue/APP-123")
    }

    @Test
    fun `승인 대기 중이면 pendingApproval로 노출한다`() {
        val f = fixture()
        val chatId = service(f.userId, f.noteId).chatId
        toolApprovalJpaRepository.saveAndFlush(
            ToolApproval.create("0K9GVJT2C4Q7F", chatId, f.userId, "linear.create_issue", "Linear 이슈 생성"),
        )

        val pending = requireNotNull(service(f.userId, f.noteId).pendingApproval)

        assertThat(pending.approvalId).isEqualTo("0K9GVJT2C4Q7F")
        assertThat(pending.tool).isEqualTo("linear.create_issue")
        assertThat(pending.summary).isEqualTo("Linear 이슈 생성")
    }

    @Test
    fun `대기 상한을 넘긴 PENDING은 pendingApproval로 노출하지 않는다`() {
        // 프로세스가 죽어 relay 정리가 못 돈 row — 재개할 스트림이 없어 승인해도 해소되지 않는다.
        val f = fixture()
        val chatId = service(f.userId, f.noteId).chatId
        toolApprovalJpaRepository.saveAndFlush(
            ToolApproval.create("0K9GVJT2C4Q7F", chatId, f.userId, "linear.create_issue", "Linear 이슈 생성"),
        )
        jdbcTemplate.update(
            "update agent_chat_approvals set created_at = ? where id = ?",
            Timestamp.from(Instant.now().minus(ToolApproval.WAIT_TIMEOUT).minusSeconds(1)),
            "0K9GVJT2C4Q7F",
        )

        assertThat(service(f.userId, f.noteId).pendingApproval).isNull()
    }

    @Test
    fun `해소된 승인은 pendingApproval이 null이다`() {
        val f = fixture()
        val chatId = service(f.userId, f.noteId).chatId
        val approval = ToolApproval.create("0K9GVJT2C4Q7F", chatId, f.userId, "linear.create_issue", null)
        approval.resolve(ToolApprovalStatus.APPROVED)
        toolApprovalJpaRepository.saveAndFlush(approval)

        assertThat(service(f.userId, f.noteId).pendingApproval).isNull()
    }

    @Test
    fun `잠금 보유 중이면 보유자 이름과 함께 locked다`() {
        val f = fixture()
        startMeeting(f.noteId, f.userId)
        lockHandler.acquire(f.userId, f.noteId)

        val result = service(f.userId, f.noteId)

        assertThat(result.locked).isTrue()
        assertThat(result.lockedBy).isEqualTo("테스트")
    }

    @Test
    fun `만료된 잠금은 locked가 아니다`() {
        val f = fixture()
        startMeeting(f.noteId, f.userId)
        lockHandler.acquire(f.userId, f.noteId)
        expireLock(f.noteId, f.userId)

        val result = service(f.userId, f.noteId)

        assertThat(result.locked).isFalse()
        assertThat(result.lockedBy).isNull()
    }

    @Test
    fun `워크스페이스 비멤버는 조회할 수 없다`() {
        val f = fixture()
        val outsider = fixture()

        assertThatThrownBy { service(outsider.userId, f.noteId) }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
        assertThat(noteSharedChatJpaRepository.findByNoteId(f.noteId)).isNull()
    }

    private fun fixture() = saveMemberWithNote(
        workspaceJpaRepository,
        userJpaRepository,
        memberJpaRepository,
        projectJpaRepository,
        noteJpaRepository,
    )

    private fun startMeeting(noteId: String, userId: String) {
        val note = requireNotNull(noteJpaRepository.findByIdOrNull(noteId))
        note.startMeetingBy(userId)
        noteJpaRepository.saveAndFlush(note)
    }

    private fun expireLock(noteId: String, userId: String) {
        val chat = requireNotNull(noteSharedChatJpaRepository.findByNoteId(noteId))
        chat.releaseLock()
        chat.acquireLock(userId, Instant.now().minusSeconds(1000), 1)
        noteSharedChatJpaRepository.saveAndFlush(chat)
    }

    private fun saveMessage(chatId: String, role: NoteSharedChatMessageRole, authorUserId: String?, content: String) {
        noteSharedChatMessageJpaRepository.saveAndFlush(
            NoteSharedChatMessage.create(chatId, role, authorUserId, content),
        )
    }
}
