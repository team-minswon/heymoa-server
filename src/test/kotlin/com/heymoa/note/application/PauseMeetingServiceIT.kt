package com.heymoa.note.application

import com.heymoa.note.application.exception.MeetingNotInProgressException
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.transcription.application.exception.ActiveTranscriptionSessionException
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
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
import java.time.Clock
import java.util.UUID

class PauseMeetingServiceIT(
    private val service: PauseMeetingService,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val clock: Clock,
) : AbstractIntegrationTest() {
    @Test
    fun `시작자가 진행 중인 회의를 중지하면 PAUSED가 된다`() {
        val fixture = saveFixture()
        fixture.note.startMeetingBy(requireNotNull(fixture.starter.id))
        noteJpaRepository.saveAndFlush(fixture.note)

        val status = service(requireNotNull(fixture.starter.id), requireNotNull(fixture.note.id))

        assertThat(status).isEqualTo(MeetingStatus.PAUSED)
        val note = noteJpaRepository.findById(requireNotNull(fixture.note.id)).orElseThrow()
        assertThat(note.meetingStatus).isEqualTo(MeetingStatus.PAUSED)
    }

    @Test
    fun `시작자가 아니면 중지를 거부한다`() {
        val fixture = saveFixture()
        fixture.note.startMeetingBy(requireNotNull(fixture.starter.id))
        noteJpaRepository.saveAndFlush(fixture.note)

        assertThatThrownBy { service(requireNotNull(fixture.other.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(NotMeetingStarterException::class.java)
    }

    @Test
    fun `이미 중지된 회의는 다시 중지할 수 없다`() {
        val fixture = saveFixture()
        fixture.note.startMeetingBy(requireNotNull(fixture.starter.id))
        fixture.note.pauseMeeting(requireNotNull(fixture.starter.id))
        noteJpaRepository.saveAndFlush(fixture.note)

        assertThatThrownBy { service(requireNotNull(fixture.starter.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingNotInProgressException::class.java)
    }

    @Test
    fun `ACTIVE 전사 세션이 있으면 거부한다`() {
        val fixture = saveFixture()
        fixture.note.startMeetingBy(requireNotNull(fixture.starter.id))
        noteJpaRepository.saveAndFlush(fixture.note)
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            clock.instant().plusSeconds(60),
        )
        session.activate(clock.instant())
        sessionJpaRepository.saveAndFlush(session)

        assertThatThrownBy { service(requireNotNull(fixture.starter.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(ActiveTranscriptionSessionException::class.java)
    }

    @Test
    fun `READY 전사 세션은 중단하고 중지를 진행한다`() {
        val fixture = saveFixture()
        fixture.note.startMeetingBy(requireNotNull(fixture.starter.id))
        noteJpaRepository.saveAndFlush(fixture.note)
        val ready = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(requireNotNull(fixture.note.id), clock.instant().plusSeconds(60)),
        )

        service(requireNotNull(fixture.starter.id), requireNotNull(fixture.note.id))

        val interrupted = sessionJpaRepository.findById(requireNotNull(ready.id)).orElseThrow()
        assertThat(interrupted.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(interrupted.endReason).isEqualTo(TranscriptionSessionEndReason.MEETING_PAUSED)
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
