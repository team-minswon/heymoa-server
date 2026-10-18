package com.heymoa.workspace.application

import com.heymoa.diarization.application.SpeakerAssignmentRepository
import com.heymoa.diarization.domain.SpeakerAssignment
import com.heymoa.note.application.NoteParticipantRepository
import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.domain.NoteParticipant
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.workspace.application.exception.WorkspaceAccessDeniedException
import com.heymoa.workspace.application.exception.WorkspaceMemberNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

/** 멤버 표시 이름 변경 (APP-1204). 이름은 id 로 조인해 읽으므로 바꾼 즉시 그 워크스페이스의 모든 자리에 보여야 한다. */
class RenameWorkspaceMemberServiceIT(
    private val renameWorkspaceMember: RenameWorkspaceMemberService,
    private val getWorkspaceMembers: GetWorkspaceMembersService,
    private val memberQueryDao: WorkspaceMemberQueryDao,
    private val noteQueryDao: NoteQueryDao,
    private val participants: NoteParticipantRepository,
    private val speakerAssignments: SpeakerAssignmentRepository,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private lateinit var admin: MemberWithNote

    @BeforeEach
    fun prepare() {
        admin = fixtures.memberWithNote(role = WorkspaceMemberRole.ADMIN, user = fixtures.user(name = "상어"))
    }

    @Test
    fun `본인이 이름을 바꾸면 목록에 표시 이름과 계정 이름이 갈려 나온다`() {
        val renamed = renameWorkspaceMember(admin.workspaceId, admin.userId, admin.userId, "  김민수 ")

        assertThat(renamed.name).isEqualTo("김민수")
        assertThat(renamed.displayName).isEqualTo("김민수")
        assertThat(renamed.accountName).isEqualTo("상어")
        val listed = getWorkspaceMembers(admin.workspaceId, admin.userId).single()
        assertThat(listed).isEqualTo(renamed)
    }

    @Test
    fun `비우거나 공백만 보내면 계정 이름으로 되돌린다`() {
        renameWorkspaceMember(admin.workspaceId, admin.userId, admin.userId, "김민수")

        val blank = renameWorkspaceMember(admin.workspaceId, admin.userId, admin.userId, "   ")
        assertThat(blank.displayName).isNull()
        assertThat(blank.name).isEqualTo("상어")

        renameWorkspaceMember(admin.workspaceId, admin.userId, admin.userId, "김민수")
        assertThat(renameWorkspaceMember(admin.workspaceId, admin.userId, admin.userId, null).name).isEqualTo("상어")
    }

    @Test
    fun `줄바꿈은 접고 상한 30자까지 받는다`() {
        assertThat(renameWorkspaceMember(admin.workspaceId, admin.userId, admin.userId, "김\n민수").name).isEqualTo("김 민수")
        val longest = "가".repeat(30)
        assertThat(
            renameWorkspaceMember(admin.workspaceId, admin.userId, admin.userId, longest).name,
        ).isEqualTo(longest)
    }

    @Test
    fun `ADMIN 은 다른 멤버 이름을 바꾸고 MEMBER 는 남의 이름을 못 바꾼다`() {
        val member = fixtures.addMember(admin.workspace, name = "고래")
        val memberId = requireNotNull(member.id)

        assertThat(renameWorkspaceMember(admin.workspaceId, admin.userId, memberId, "박서준").name).isEqualTo("박서준")
        assertThatThrownBy { renameWorkspaceMember(admin.workspaceId, memberId, admin.userId, "바꿈") }
            .isInstanceOf(WorkspaceAccessDeniedException::class.java)
        assertThat(renameWorkspaceMember(admin.workspaceId, memberId, memberId, "서준").name).isEqualTo("서준")
    }

    @Test
    fun `멤버가 아닌 사람의 이름은 바꿀 수 없다`() {
        val outsider = requireNotNull(fixtures.user().id)

        assertThatThrownBy { renameWorkspaceMember(admin.workspaceId, admin.userId, outsider, "누구") }
            .isInstanceOf(WorkspaceMemberNotFoundException::class.java)
    }

    @Test
    fun `바꾼 이름이 참석자와 화자 지정에 곧바로 보이고 다른 워크스페이스에는 번지지 않는다`() {
        val participant = participants.saveAll(listOf(NoteParticipant.member(admin.noteId, admin.userId))).single()
        speakerAssignments.save(SpeakerAssignment.create(admin.noteId, "S1", participant.id, admin.userId))
        val other = fixtures.workspace("다른 팀")
        fixtures.member(other, admin.user)

        renameWorkspaceMember(admin.workspaceId, admin.userId, admin.userId, "김민수")

        assertThat(noteQueryDao.findParticipantsByNoteIds(listOf(admin.noteId)).single().toInfo().name)
            .isEqualTo("김민수")
        assertThat(speakerAssignments.findAssignedByNoteId(admin.noteId).single().name).isEqualTo("김민수")
        assertThat(memberQueryDao.findNames(requireNotNull(other.id), listOf(admin.userId)))
            .isEqualTo(mapOf(admin.userId to "상어"))
    }

    @Test
    fun `떠난 사람의 이름은 계정 이름으로 남는다`() {
        val departed = requireNotNull(fixtures.user(name = "떠난 사람").id)

        assertThat(memberQueryDao.findNames(admin.workspaceId, listOf(departed, admin.userId)))
            .isEqualTo(mapOf(departed to "떠난 사람", admin.userId to "상어"))
    }
}
