package com.heymoa.eventstream.application

import com.heymoa.agentchat.application.CreateAgentChatService
import com.heymoa.agentchat.application.DeleteAgentChatService
import com.heymoa.agentchat.application.RenameAgentChatService
import com.heymoa.agentchat.application.dto.CreateAgentChatCommand
import com.heymoa.eventstream.presentation.api.EmittedFrame
import com.heymoa.eventstream.presentation.api.EventStreamRegistry
import com.heymoa.eventstream.presentation.api.RecordingEmitter
import com.heymoa.note.application.CreateNoteService
import com.heymoa.note.application.DeleteNoteService
import com.heymoa.note.application.dto.CreateNoteCommand
import com.heymoa.notification.application.MarkNotificationReadService
import com.heymoa.notification.domain.NotificationKind
import com.heymoa.shared.application.event.NotificationRequested
import com.heymoa.shared.domain.UserEventHint
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.AcceptWorkspaceInvitationService
import com.heymoa.workspace.application.DeclineWorkspaceInvitationService
import com.heymoa.workspace.application.RemoveWorkspaceMemberService
import com.heymoa.workspace.application.exception.InvitationExpiredException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test
import org.springframework.context.ApplicationEventPublisher
import org.springframework.test.util.ReflectionTestUtils
import org.springframework.transaction.support.TransactionTemplate
import java.time.Duration
import java.time.Instant

/**
 * 목록·알림·멤버십 힌트 원천이 **커밋 뒤에만** 실제 연결까지 닿는지 본다 (APP-1343). 서비스 → 커밋 콜백 → 발행 큐 → Valkey →
 * 인스턴스 구독자 → 레지스트리 → 연결 전 구간이다. 롤백은 같은 서비스를 바깥 트랜잭션 안에서 부르고 바깥을 되돌린다.
 * 원천이 빠졌는지는 `UserEventHintSourceCoverageTest` 가 소스로 본다.
 */
class UserEventHintSourcesIT(
    private val registry: EventStreamRegistry,
    private val fixtures: Fixtures,
    private val transactions: TransactionTemplate,
    private val events: ApplicationEventPublisher,
    private val createNote: CreateNoteService,
    private val deleteNote: DeleteNoteService,
    private val createChat: CreateAgentChatService,
    private val deleteChat: DeleteAgentChatService,
    private val renameChat: RenameAgentChatService,
    private val markRead: MarkNotificationReadService,
    private val decline: DeclineWorkspaceInvitationService,
    private val accept: AcceptWorkspaceInvitationService,
    private val removeMember: RemoveWorkspaceMemberService,
) : AbstractIntegrationTest() {
    private val emitters = mutableListOf<RecordingEmitter>()

    /** 같은 컨텍스트의 다른 검사(`DrainSignalIT`)가 드레인 신호를 냈을 수 있다. 남은 창이 새 연결을 곧바로 닫지 않게 지운다. */
    @BeforeEach
    fun resetDrain() = ReflectionTestUtils.setField(registry, "closeWindow", null)

    @AfterEach
    fun disconnect() = emitters.forEach(RecordingEmitter::disconnect)

    private fun connect(userId: String): RecordingEmitter = RecordingEmitter().also {
        emitters += it
        registry.open(userId, null, it)
        assertThat(it.nextEvent()?.name).isEqualTo("ready")
    }

    /** 이름이 [name] 인 다음 이벤트. 사이의 다른 힌트(같은 변경의 `note.changed` 등)는 건너뛴다. */
    private fun RecordingEmitter.next(name: String, timeout: Duration = Duration.ofSeconds(5)): EmittedFrame? {
        val deadline = Instant.now().plus(timeout)
        while (Instant.now().isBefore(deadline)) {
            val frame = nextEvent(Duration.between(Instant.now(), deadline)) ?: return null
            if (frame.name == name) return frame
        }
        return null
    }

    private fun RecordingEmitter.nothing(name: String) = assertThat(next(name, Duration.ofMillis(700))).isNull()

    private fun rolledBack(block: () -> Unit) = transactions.executeWithoutResult {
        block()
        it.setRollbackOnly()
    }

    @Test
    fun `노트를 만들고 지우면 같은 워크스페이스의 다른 멤버가 notes changed 를 받고 롤백되면 받지 않는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val other = connect(requireNotNull(fixtures.addMember(f.workspace).id))

        rolledBack { createNote(CreateNoteCommand(f.userId, f.projectId, "되돌릴 회의")) }
        other.nothing(UserEventHint.NOTES_CHANGED)

        createNote(CreateNoteCommand(f.userId, f.projectId, "새 회의"))
        assertThat(other.next(UserEventHint.NOTES_CHANGED)?.payload)
            .containsEntry("workspaceId", f.workspaceId)
            .containsEntry("projectId", f.projectId)

        deleteNote(f.userId, f.noteId)
        assertThat(other.next(UserEventHint.NOTES_CHANGED)?.payload).containsEntry("workspaceId", f.workspaceId)
    }

    @Test
    fun `채팅을 만들면 chats changed 는 그 주인에게만 가고 롤백되면 가지 않는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val owner = connect(f.userId)
        val other = connect(requireNotNull(fixtures.addMember(f.workspace).id))

        rolledBack { createChat(f.userId, f.workspaceId, CreateAgentChatCommand(null)) }
        owner.nothing(UserEventHint.CHATS_CHANGED)

        createChat(f.userId, f.workspaceId, CreateAgentChatCommand(null))
        assertThat(owner.next(UserEventHint.CHATS_CHANGED)?.payload).containsEntry("workspaceId", f.workspaceId)
        other.nothing(UserEventHint.CHATS_CHANGED)
    }

    @Test
    fun `채팅을 지우면 chats changed 는 그 주인에게만 가고 롤백되면 가지 않는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val chatId = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)
        val owner = connect(f.userId)
        val other = connect(requireNotNull(fixtures.addMember(f.workspace).id))

        rolledBack { deleteChat(f.userId, chatId) }
        owner.nothing(UserEventHint.CHATS_CHANGED)

        deleteChat(f.userId, chatId)
        assertThat(owner.next(UserEventHint.CHATS_CHANGED)?.payload).containsEntry("workspaceId", f.workspaceId)
        other.nothing(UserEventHint.CHATS_CHANGED)
    }

    /** 같은 이름이면 쓰지 않으니 알림도 없다(APP-1431). AI 제목의 알림은 같은 힌트라 여기서는 이름 변경만 본다. */
    @Test
    fun `채팅 이름을 바꾸면 chats changed 가 주인에게 가고 롤백되거나 같은 이름이면 가지 않는다`() {
        val f = fixtures.memberWithNote(WorkspaceMemberRole.ADMIN)
        val chatId = requireNotNull(fixtures.agentChat(f.userId, f.workspaceId).id)
        val owner = connect(f.userId)

        rolledBack { renameChat(f.userId, chatId, "되돌릴 이름") }
        owner.nothing(UserEventHint.CHATS_CHANGED)

        renameChat(f.userId, chatId, "새 이름")
        assertThat(owner.next(UserEventHint.CHATS_CHANGED)?.payload).containsEntry("workspaceId", f.workspaceId)

        renameChat(f.userId, chatId, "새 이름")
        owner.nothing(UserEventHint.CHATS_CHANGED)
    }

    @Test
    fun `알림 생성과 읽음은 notifications changed 를 내고 롤백되면 내지 않는다`() {
        val user = fixtures.user()
        val userId = requireNotNull(user.id)
        val stream = connect(userId)
        val workspaceId = requireNotNull(fixtures.workspace().id)
        val request = NotificationRequested(
            kind = NotificationKind.WORKSPACE_INVITATION.name,
            recipientUserId = userId,
            resourceId = "0K9GVJT2C4Q9Z",
            payload = mapOf("workspaceId" to workspaceId, "workspaceName" to "제품팀"),
            workspaceId = workspaceId,
        )

        rolledBack { events.publishEvent(request) }
        stream.nothing(UserEventHint.NOTIFICATIONS_CHANGED)

        transactions.executeWithoutResult { events.publishEvent(request) }
        assertThat(stream.next(UserEventHint.NOTIFICATIONS_CHANGED)).isNotNull()

        val notification = fixtures.invitationNotification(userId)
        rolledBack { markRead(requireNotNull(notification.id), userId) }
        stream.nothing(UserEventHint.NOTIFICATIONS_CHANGED)
        markRead(requireNotNull(notification.id), userId)
        assertThat(stream.next(UserEventHint.NOTIFICATIONS_CHANGED)).isNotNull()
    }

    @Test
    fun `초대 거절은 notifications changed 를 내고 만료는 예외를 던져도 커밋되어 낸다`() {
        val declined = fixtures.pendingInvitation()
        val stream = connect(declined.inviteeId)
        rolledBack { decline(declined.invitationId, declined.inviteeId) }
        stream.nothing(UserEventHint.NOTIFICATIONS_CHANGED)
        decline(declined.invitationId, declined.inviteeId)
        assertThat(stream.next(UserEventHint.NOTIFICATIONS_CHANGED)).isNotNull()

        val expired = fixtures.pendingInvitation(expiresAt = Instant.now().minusSeconds(60))
        val expiredStream = connect(expired.inviteeId)
        assertThatThrownBy { accept(expired.invitationId, expired.inviteeId) }
            .isInstanceOf(InvitationExpiredException::class.java)
        assertThat(expiredStream.next(UserEventHint.NOTIFICATIONS_CHANGED)).isNotNull()
        expiredStream.nothing(UserEventHint.MEMBERSHIP_CHANGED)
    }

    @Test
    fun `초대를 수락하면 연결이 새 워크스페이스를 구독한다`() {
        val invited = fixtures.pendingInvitation()
        val stream = connect(invited.inviteeId)

        accept(invited.invitationId, invited.inviteeId)

        assertThat(stream.next(UserEventHint.MEMBERSHIP_CHANGED)?.payload)
            .containsEntry("workspaceId", invited.workspaceId)
        // 재확인 주기를 기다리지 않고 곧바로 새 워크스페이스의 힌트를 받는다
        createNote(
            CreateNoteCommand(invited.adminId, requireNotNull(fixtures.project(invited.workspace).id), "새 회의"),
        )
        assertThat(stream.next(UserEventHint.NOTES_CHANGED)?.payload).containsEntry("workspaceId", invited.workspaceId)
    }

    @Test
    fun `추방하면 커밋 뒤 membership changed 가 그 사용자에게 가고 롤백되면 가지 않는다`() {
        val f = fixtures.memberWithNote(role = WorkspaceMemberRole.ADMIN)
        val target = fixtures.addMember(f.workspace)
        val targetId = requireNotNull(target.id)
        val stream = connect(targetId)

        rolledBack { removeMember(f.workspaceId, f.userId, targetId) }
        stream.nothing(UserEventHint.MEMBERSHIP_CHANGED)

        removeMember(f.workspaceId, f.userId, targetId)
        assertThat(stream.next(UserEventHint.MEMBERSHIP_CHANGED)?.payload).containsEntry("workspaceId", f.workspaceId)
    }
}
