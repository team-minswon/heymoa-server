package com.heymoa.workspace.application

import com.heymoa.note.application.CreateNoteGuestParticipantService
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

/** 임시 참여자 이름 변경 (APP-1193). 화자 지정이 그대로인지는 AssignNoteSpeakerServiceIT 가 고정한다. */
class RenameWorkspaceGuestServiceIT(
    private val renameWorkspaceGuest: RenameWorkspaceGuestService,
    private val getWorkspaceGuests: GetWorkspaceGuestsService,
    private val createGuestParticipant: CreateNoteGuestParticipantService,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private lateinit var admin: MemberWithNote
    private lateinit var guestId: String

    @BeforeEach
    fun prepare() {
        admin = fixtures.memberWithNote(role = WorkspaceMemberRole.ADMIN)
        guestId = requireNotNull(
            createGuestParticipant(CreateNoteGuestParticipantCommand(admin.userId, admin.noteId, "박서준"))
                .participants.single().guestId,
        )
    }

    @Test
    fun `이름을 바꾸면 같은 id 로 목록에 새 이름이 나오고 회의 수는 그대로다`() {
        val renamed = renameWorkspaceGuest(admin.workspaceId, admin.userId, guestId, " 박서준2 ")

        assertThat(renamed.guestId).isEqualTo(guestId)
        assertThat(renamed.displayName).isEqualTo("박서준2")
        assertThat(renamed.noteCount).isEqualTo(1)
        val listed = getWorkspaceGuests(admin.workspaceId, admin.userId).guests.single()
        assertThat(listed.guestId).isEqualTo(guestId)
        assertThat(listed.displayName).isEqualTo("박서준2")
    }

    @Test
    fun `다른 임시 참여자와 같은 이름도 허용한다`() {
        createGuestParticipant(CreateNoteGuestParticipantCommand(admin.userId, admin.noteId, "김민수"))

        renameWorkspaceGuest(admin.workspaceId, admin.userId, guestId, "김민수")

        assertThat(getWorkspaceGuests(admin.workspaceId, admin.userId).guests.map { it.displayName })
            .containsExactly("김민수", "김민수")
    }

    @Test
    fun `빈 이름은 도메인이 거절한다`() {
        assertThatThrownBy { renameWorkspaceGuest(admin.workspaceId, admin.userId, guestId, "  ") }
            .isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun `ADMIN이 아니면 바꿀 수 없다`() {
        val member = requireNotNull(fixtures.addMember(admin.workspace, "일반").id)

        assertThatThrownBy { renameWorkspaceGuest(admin.workspaceId, member, guestId, "바꿈") }
            .isInstanceOf(WorkspaceAccessDeniedException::class.java)
        assertThat(getWorkspaceGuests(admin.workspaceId, admin.userId).guests.single().displayName).isEqualTo("박서준")
    }

    @Test
    fun `다른 워크스페이스의 임시 참여자는 바꿀 수 없다`() {
        val other = fixtures.memberWithNote(role = WorkspaceMemberRole.ADMIN)

        assertThatThrownBy { renameWorkspaceGuest(other.workspaceId, other.userId, guestId, "바꿈") }
            .isInstanceOf(WorkspaceGuestNotFoundException::class.java)
    }
}
