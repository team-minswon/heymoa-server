package com.heymoa.workspace.application

import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test

/** 회의 없이 만드는 임시 참여자. 목록에 회의 0개로 나오고, 일반 멤버도 만든다. */
class CreateWorkspaceGuestServiceIT(
    private val createWorkspaceGuest: CreateWorkspaceGuestService,
    private val getWorkspaceGuests: GetWorkspaceGuestsService,
    private val fixtures: Fixtures,
) : AbstractIntegrationTest() {
    @Test
    fun `일반 멤버가 만든 임시 참여자는 회의 0개로 목록에 나온다`() {
        val owner = fixtures.memberWithNote(role = WorkspaceMemberRole.ADMIN)
        val member = requireNotNull(fixtures.addMember(owner.workspace, "일반").id)

        val created = createWorkspaceGuest(owner.workspaceId, member, " 박서준 ")

        assertThat(created.displayName).isEqualTo("박서준")
        assertThat(created.noteCount).isZero()
        val listed = getWorkspaceGuests(owner.workspaceId, owner.userId).guests.single()
        assertThat(listed.guestId).isEqualTo(created.guestId)
        assertThat(listed.noteCount).isZero()
    }

    @Test
    fun `멤버가 아니면 만들 수 없다`() {
        val owner = fixtures.memberWithNote(role = WorkspaceMemberRole.ADMIN)
        val outsider = fixtures.memberWithNote(role = WorkspaceMemberRole.ADMIN)

        assertThatThrownBy { createWorkspaceGuest(owner.workspaceId, outsider.userId, "박서준") }
            .isInstanceOf(WorkspaceNotFoundException::class.java)
        assertThat(getWorkspaceGuests(owner.workspaceId, owner.userId).guests).isEmpty()
    }
}
