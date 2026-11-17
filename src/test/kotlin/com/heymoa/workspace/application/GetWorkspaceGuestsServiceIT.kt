package com.heymoa.workspace.application

import com.heymoa.note.application.CreateNoteGuestParticipantService
import com.heymoa.note.application.dto.CreateNoteGuestParticipantCommand
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.MemberWithNote
import com.heymoa.workspace.application.dto.WorkspaceGuestCursor
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.Test

class GetWorkspaceGuestsServiceIT(
    private val service: GetWorkspaceGuestsService,
    private val createGuestParticipant: CreateNoteGuestParticipantService,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    private lateinit var admin: MemberWithNote

    @BeforeEach
    fun prepare() {
        admin = fixtures.memberWithNote(role = WorkspaceMemberRole.ADMIN)
        listOf("마", "가", "다", "나", "다", "라").forEach { name ->
            createGuestParticipant(CreateNoteGuestParticipantCommand(admin.userId, admin.noteId, name))
        }
    }

    @Test
    fun `쪽 크기를 안 보내면 전건이 이름순으로 나오고 더 없다고 한다`() {
        val page = service(admin.workspaceId, admin.userId)

        assertThat(page.guests.map { it.displayName }).containsExactly("가", "나", "다", "다", "라", "마")
        assertThat(page.totalCount).isEqualTo(6)
        assertThat(page.hasMore).isFalse()
        assertThat(page.nextCursor).isNull()
    }

    @Test
    fun `커서를 이어 읽으면 전건이 중복도 누락도 없이 나오고 전체 수는 늘 같다`() {
        val seen = mutableListOf<String>()
        val totals = mutableSetOf<Long>()
        var after: WorkspaceGuestCursor? = null
        do {
            val page = service(admin.workspaceId, admin.userId, 2, after?.displayName, after?.guestId)
            seen += page.guests.map { it.guestId }
            totals += page.totalCount
            after = page.nextCursor
            assertThat(page.hasMore).isEqualTo(after != null)
        } while (after != null)

        val all = service(admin.workspaceId, admin.userId).guests.map { it.guestId }
        assertThat(seen).containsExactlyElementsOf(all)
        assertThat(seen).doesNotHaveDuplicates()
        assertThat(totals).containsExactly(6L)
    }

    @Test
    fun `같은 이름이 쪽 경계를 가르면 둘째도 빠지지 않고 나온다`() {
        val first = service(admin.workspaceId, admin.userId, 3)
        assertThat(first.guests.map { it.displayName }).containsExactly("가", "나", "다")
        val cursor = requireNotNull(first.nextCursor)

        val second = service(admin.workspaceId, admin.userId, 3, cursor.displayName, cursor.guestId)

        assertThat(second.guests.map { it.displayName }).containsExactly("다", "라", "마")
        assertThat(second.guests.first().guestId).isNotEqualTo(first.guests.last().guestId)
    }

    @Test
    fun `딱 맞게 끝나는 쪽은 뒤에 더 있다고 하지 않는다`() {
        val page = service(admin.workspaceId, admin.userId, 6)

        assertThat(page.guests).hasSize(6)
        assertThat(page.totalCount).isEqualTo(6)
        assertThat(page.hasMore).isFalse()
        assertThat(page.nextCursor).isNull()
    }

    @Test
    fun `커서가 하나만 오면 처음부터 읽는다`() {
        val page = service(admin.workspaceId, admin.userId, 2, "다", null)

        assertThat(page.guests.map { it.displayName }).containsExactly("가", "나")
    }

    @Test
    fun `쪽을 끊어도 회의 수는 전과 같다`() {
        val page = service(admin.workspaceId, admin.userId, 3)

        assertThat(page.guests.map { it.noteCount }).containsOnly(1L)
    }
}
