package com.heymoa.workspace.application

import com.heymoa.note.application.CreateNoteGuestParticipantService
import com.heymoa.note.application.NoteParticipantHandler
import com.heymoa.note.application.dto.CreateNoteGuestParticipantCommand
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceGuestNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class DeleteWorkspaceGuestServiceIT(
    private val deleteWorkspaceGuest: DeleteWorkspaceGuestService,
    private val getWorkspaceGuests: GetWorkspaceGuestsService,
    private val createGuestParticipant: CreateNoteGuestParticipantService,
    private val participantHandler: NoteParticipantHandler,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private lateinit var admin: MemberWithNote
    private lateinit var guestId: String

    @BeforeEach
    fun prepare() {
        admin = fixtures.memberWithNote(role = WorkspaceMemberRole.ADMIN)
        val participants =
            createGuestParticipant(CreateNoteGuestParticipantCommand(admin.userId, admin.noteId, "박서준")).participants
        guestId = requireNotNull(participants.single().guestId)
    }

    @Test
    fun `지우면 그 참여 기록이 회의에서 함께 사라진다`() {
        val affectedNoteCount = deleteWorkspaceGuest(admin.workspaceId, admin.userId, guestId)

        assertThat(affectedNoteCount).isEqualTo(1)
        assertThat(participantHandler.resolve(admin.noteId)).isEmpty()
        assertThat(getWorkspaceGuests(admin.workspaceId, admin.userId).guests).isEmpty()
    }

    @Test
    fun `지우기 전에 쓰이고 있는 회의록 수를 알 수 있다`() {
        val secondNote = requireNotNull(fixtures.note(admin.project, "두 번째 회의").id)
        createGuestParticipant(CreateNoteGuestParticipantCommand(admin.userId, secondNote, "박서준")).participants

        val guests = getWorkspaceGuests(admin.workspaceId, admin.userId).guests

        assertThat(guests).hasSize(2)
        assertThat(guests.map { it.noteCount }).containsExactly(1L, 1L)
    }

    @Test
    fun `ADMIN이 아니면 지울 수 없다`() {
        val member = requireNotNull(fixtures.addMember(admin.workspace, "일반").id)

        assertThatThrownBy { deleteWorkspaceGuest(admin.workspaceId, member, guestId) }
            .isInstanceOf(WorkspaceAccessDeniedException::class.java)

        assertThat(participantHandler.resolve(admin.noteId)).hasSize(1)
    }

    @Test
    fun `다른 워크스페이스의 임시 참여자는 지울 수 없다`() {
        val other = fixtures.memberWithNote(role = WorkspaceMemberRole.ADMIN)

        assertThatThrownBy { deleteWorkspaceGuest(other.workspaceId, other.userId, guestId) }
            .isInstanceOf(WorkspaceGuestNotFoundException::class.java)

        assertThat(participantHandler.resolve(admin.noteId)).hasSize(1)
    }
}
