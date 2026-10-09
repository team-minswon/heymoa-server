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

/**
 * 임시 참여자를 지우면 무엇이 함께 사라지는가 (APP-490).
 *
 * **연쇄로 지우는 것은 서비스가 아니라 DB 다** — `note_participants.guest_id` 의
 * `ON DELETE CASCADE` 가 참여 기록을 지우고, 거기 걸린 `speaker_assignments.participant_id` 가
 * 화자 연결을 지운다. 서비스 코드에는 그 문장이 없으므로 진짜 Postgres 를 태워야 확인된다.
 */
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

    /** 「지우기 전에 회의록 수를 알 수 있다」 — 목록이 그 숫자를 들고 있어야 한다. */
    @Test
    fun `지우기 전에 쓰이고 있는 회의록 수를 알 수 있다`() {
        val secondNote = requireNotNull(fixtures.note(admin.project, "두 번째 회의").id)
        createGuestParticipant(CreateNoteGuestParticipantCommand(admin.userId, secondNote, "박서준")).participants

        val guests = getWorkspaceGuests(admin.workspaceId, admin.userId).guests

        // 이름이 같아도 다른 사람이라 둘이고, 각자 자기 회의 하나씩만 센다.
        assertThat(guests).hasSize(2)
        assertThat(guests.map { it.noteCount }).containsExactly(1L, 1L)
    }

    /** 회의에 한 번도 안 들어간 임시 참여자는 0이다 — `count(*)` 였다면 1로 세어졌을 자리. */
    @Test
    fun `참여 기록이 사라진 뒤에는 회의 수가 0이다`() {
        val other = fixtures.memberWithNote(role = WorkspaceMemberRole.ADMIN)
        val guests = getWorkspaceGuests(other.workspaceId, other.userId).guests

        assertThat(guests).isEmpty()
    }

    @Test
    fun `ADMIN이 아니면 지울 수 없다`() {
        val member = requireNotNull(fixtures.addMember(admin.workspace, "일반").id)

        assertThatThrownBy { deleteWorkspaceGuest(admin.workspaceId, member, guestId) }
            .isInstanceOf(WorkspaceAccessDeniedException::class.java)

        assertThat(participantHandler.resolve(admin.noteId)).hasSize(1)
    }

    /** 식별자만 있으면 부를 수 있는 자리라 워크스페이스가 다르면 없는 것으로 본다. */
    @Test
    fun `다른 워크스페이스의 임시 참여자는 지울 수 없다`() {
        val other = fixtures.memberWithNote(role = WorkspaceMemberRole.ADMIN)

        assertThatThrownBy { deleteWorkspaceGuest(other.workspaceId, other.userId, guestId) }
            .isInstanceOf(WorkspaceGuestNotFoundException::class.java)

        assertThat(participantHandler.resolve(admin.noteId)).hasSize(1)
    }
}
