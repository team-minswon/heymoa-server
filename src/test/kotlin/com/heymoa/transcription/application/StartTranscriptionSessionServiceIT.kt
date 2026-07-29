package com.heymoa.transcription.application

import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.note.application.event.NoteMeetingStartedEvent
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.transcription.application.dto.StartTranscriptionSessionCommand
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
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import java.time.Clock
import java.util.*
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

@RecordApplicationEvents
class StartTranscriptionSessionServiceIT(
    private val service: StartTranscriptionSessionService,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val memberJpaRepository: WorkspaceMemberJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val clock: Clock,
) : AbstractIntegrationTest() {
    @Autowired
    private lateinit var applicationEvents: ApplicationEvents

    @Test
    fun `접근 가능한 노트에 READY 세션을 생성한다`() {
        val fixture = saveFixture()

        val result = service(command(fixture))

        assertThat(result.status).isEqualTo(TranscriptionSessionStatus.READY)
        assertThat(result.noteId).isEqualTo(fixture.note.id)
        assertThat(result.readyExpiresAt).isAfter(clock.instant())
    }

    @Test
    fun `활성 가능 세션이 있으면 새 세션을 거부한다`() {
        val fixture = saveFixture()
        service(command(fixture))

        assertThatThrownBy { service(command(fixture)) }
            .isInstanceOf(ActiveTranscriptionSessionException::class.java)
    }

    @Test
    fun `만료된 READY 세션을 중단하고 새 세션을 생성한다`() {
        val fixture = saveFixture()
        val expired = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(
                requireNotNull(fixture.note.id),
                clock.instant().minusSeconds(1),
            ),
        )

        val created = service(command(fixture))

        val interrupted = sessionJpaRepository.findById(requireNotNull(expired.id)).orElseThrow()
        assertThat(interrupted.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(interrupted.endReason).isEqualTo(TranscriptionSessionEndReason.READY_TIMEOUT)
        assertThat(created.sessionId).isNotEqualTo(expired.id)
    }

    @Test
    fun `종료된 회의의 노트에는 세션 생성을 거부한다`() {
        val fixture = saveFixture()
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        fixture.note.endMeetingBy(requireNotNull(fixture.user.id))
        noteJpaRepository.saveAndFlush(fixture.note)

        assertThatThrownBy { service(command(fixture)) }
            .isInstanceOf(MeetingAlreadyEndedException::class.java)
    }

    @Test
    fun `최초 호출자를 회의 시작자로 기록한다`() {
        val fixture = saveFixture()

        service(command(fixture))

        val note = noteJpaRepository.findById(requireNotNull(fixture.note.id)).orElseThrow()
        assertThat(note.meetingStartedById).isEqualTo(fixture.user.id)
        assertThat(note.meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
        assertThat(applicationEvents.stream(NoteMeetingStartedEvent::class.java).map { it.noteId })
            .containsExactly(fixture.note.id)
    }

    @Test
    fun `중지된 회의에서 세션을 생성하면 회의를 재개한다`() {
        val fixture = saveFixture()
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        fixture.note.pauseMeeting()
        noteJpaRepository.saveAndFlush(fixture.note)

        service(command(fixture))

        val note = noteJpaRepository.findById(requireNotNull(fixture.note.id)).orElseThrow()
        assertThat(note.meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
    }

    @Test
    fun `시작자가 아닌 멤버의 세션 생성을 거부한다`() {
        val fixture = saveFixture()
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        fixture.note.pauseMeeting()
        noteJpaRepository.saveAndFlush(fixture.note)
        val other = userJpaRepository.saveAndFlush(
            User("참여자", "${UUID.randomUUID()}@example.com", null, requireNotNull(fixture.workspaceId)),
        )
        memberJpaRepository.saveAndFlush(
            WorkspaceMember(requireNotNull(fixture.workspaceId), requireNotNull(other.id), WorkspaceMemberRole.MEMBER),
        )

        assertThatThrownBy {
            service(StartTranscriptionSessionCommand(requireNotNull(other.id), requireNotNull(fixture.note.id)))
        }.isInstanceOf(NotMeetingStarterException::class.java)
    }

    @Test
    fun `열린 세션이 있어도 시작자가 아닌 멤버는 권한 오류로 거부한다`() {
        val fixture = saveFixture()
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        noteJpaRepository.saveAndFlush(fixture.note)
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            clock.instant().plusSeconds(60),
        ).also { it.activate(clock.instant()) }
        sessionJpaRepository.saveAndFlush(session)
        val other = userJpaRepository.saveAndFlush(
            User("참여자", "${UUID.randomUUID()}@example.com", null, requireNotNull(fixture.workspaceId)),
        )
        memberJpaRepository.saveAndFlush(
            WorkspaceMember(requireNotNull(fixture.workspaceId), requireNotNull(other.id), WorkspaceMemberRole.MEMBER),
        )

        assertThatThrownBy {
            service(StartTranscriptionSessionCommand(requireNotNull(other.id), requireNotNull(fixture.note.id)))
        }.isInstanceOf(NotMeetingStarterException::class.java)
    }

    @Test
    fun `동시 생성 요청은 하나만 성공한다`() {
        val fixture = saveFixture()
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val futures = (1..2).map {
                executor.submit(
                    Callable {
                        start.await()
                        runCatching { service(command(fixture)) }
                    },
                )
            }
            start.countDown()
            val results = futures.map { it.get() }

            assertThat(results.count { it.isSuccess }).isEqualTo(1)
            assertThat(results.count { it.exceptionOrNull() is ActiveTranscriptionSessionException }).isEqualTo(1)
            assertThat(
                sessionJpaRepository.findAll().count {
                    it.status == TranscriptionSessionStatus.READY
                },
            ).isEqualTo(1)
        } finally {
            executor.shutdownNow()
        }
    }

    private data class Fixture(val user: User, val note: Note, val workspaceId: String)

    private fun saveFixture(): Fixture {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val user = userJpaRepository.saveAndFlush(
            User("테스트", "${UUID.randomUUID()}@example.com", null, requireNotNull(workspace.id)),
        )
        memberJpaRepository.saveAndFlush(
            WorkspaceMember(requireNotNull(workspace.id), requireNotNull(user.id), WorkspaceMemberRole.MEMBER),
        )
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        val note = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))
        return Fixture(user, note, requireNotNull(workspace.id))
    }

    private fun command(fixture: Fixture): StartTranscriptionSessionCommand = StartTranscriptionSessionCommand(
        requireNotNull(fixture.user.id),
        requireNotNull(fixture.note.id),
    )
}
