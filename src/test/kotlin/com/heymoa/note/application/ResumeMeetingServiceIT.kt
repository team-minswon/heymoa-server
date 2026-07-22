package com.heymoa.note.application

import com.heymoa.note.application.exception.MeetingNotPausedException
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import java.util.UUID

class ResumeMeetingServiceIT(
    private val service: ResumeMeetingService,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `시작자가 중지된 회의를 재개하면 IN_PROGRESS가 된다`() {
        val fixture = saveFixture()
        fixture.note.startMeetingBy(requireNotNull(fixture.starter.id))
        fixture.note.pauseMeeting(requireNotNull(fixture.starter.id))
        noteJpaRepository.saveAndFlush(fixture.note)

        val status = service(requireNotNull(fixture.starter.id), requireNotNull(fixture.note.id))

        assertThat(status).isEqualTo(MeetingStatus.IN_PROGRESS)
        val note = noteJpaRepository.findById(requireNotNull(fixture.note.id)).orElseThrow()
        assertThat(note.meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
    }

    @Test
    fun `시작자가 아니면 재개를 거부한다`() {
        val fixture = saveFixture()
        fixture.note.startMeetingBy(requireNotNull(fixture.starter.id))
        fixture.note.pauseMeeting(requireNotNull(fixture.starter.id))
        noteJpaRepository.saveAndFlush(fixture.note)

        assertThatThrownBy { service(requireNotNull(fixture.other.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(NotMeetingStarterException::class.java)
    }

    @Test
    fun `진행 중인 회의는 재개할 수 없다`() {
        val fixture = saveFixture()
        fixture.note.startMeetingBy(requireNotNull(fixture.starter.id))
        noteJpaRepository.saveAndFlush(fixture.note)

        assertThatThrownBy { service(requireNotNull(fixture.starter.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingNotPausedException::class.java)
    }

    private data class Fixture(val starter: User, val other: User, val note: Note)

    private fun saveFixture(): Fixture {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val starter = userJpaRepository.saveAndFlush(
            User("시작자", "${UUID.randomUUID()}@example.com", null, requireNotNull(workspace.id)),
        )
        val other = userJpaRepository.saveAndFlush(
            User("참여자", "${UUID.randomUUID()}@example.com", null, requireNotNull(workspace.id)),
        )
        memberJpaRepository.saveAndFlush(
            WorkspaceMember(requireNotNull(workspace.id), requireNotNull(starter.id), WorkspaceMemberRole.MEMBER),
        )
        memberJpaRepository.saveAndFlush(
            WorkspaceMember(requireNotNull(workspace.id), requireNotNull(other.id), WorkspaceMemberRole.MEMBER),
        )
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        val note = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))
        return Fixture(starter, other, note)
    }
}
