package com.heymoa.analysis.application

import com.heymoa.analysis.application.exception.MeetingAlreadyEndedException
import com.heymoa.analysis.application.exception.MeetingNotStartedException
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.analysis.infra.persistence.AnalysisJobJpaRepository
import com.heymoa.note.application.event.NoteMeetingEndedEvent
import com.heymoa.note.application.exception.NotMeetingStarterException
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.transcription.application.TranscriptionSessionLifecycleHandler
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
import java.util.UUID
import java.util.concurrent.Callable
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RecordApplicationEvents
class EndMeetingServiceIT(
    private val service: EndMeetingService,
    private val lifecycleHandler: TranscriptionSessionLifecycleHandler,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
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
    fun `회의를 종료하면 노트가 ENDED가 되고 PENDING 잡이 생성된다`() {
        val fixture = saveFixture()
        startAndPause(fixture)

        val result = service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThat(result.noteId).isEqualTo(fixture.note.id)
        assertThat(result.status).isEqualTo(AnalysisJobStatus.PENDING)
        val note = noteJpaRepository.findById(requireNotNull(fixture.note.id)).orElseThrow()
        assertThat(note.meetingStatus).isEqualTo(MeetingStatus.ENDED)
        val job = analysisJobJpaRepository.findById(result.analysisId).orElseThrow()
        assertThat(job.status).isEqualTo(AnalysisJobStatus.PENDING)
        assertThat(applicationEvents.stream(NoteMeetingEndedEvent::class.java).map { it.noteId })
            .containsExactly(fixture.note.id)
    }

    @Test
    fun `이미 종료된 회의는 거부한다`() {
        val fixture = saveFixture()
        startAndPause(fixture)
        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingAlreadyEndedException::class.java)
    }

    @Test
    fun `시작하지 않은 회의는 종료를 거부한다`() {
        val fixture = saveFixture()

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(MeetingNotStartedException::class.java)

        assertThat(analysisJobJpaRepository.count()).isZero()
    }

    @Test
    fun `ACTIVE 전사 세션이면 거부하고 완료 뒤 재시도하면 종료한다`() {
        val fixture = saveFixture()
        startMeeting(fixture)
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            clock.instant().plusSeconds(60),
        )
        session.activate(clock.instant())
        sessionJpaRepository.saveAndFlush(session)

        assertThatThrownBy { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(ActiveTranscriptionSessionException::class.java)

        lifecycleHandler.complete(requireNotNull(session.id))
        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.PAUSED)
        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThat(sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.COMPLETED)
        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
        assertThat(analysisJobJpaRepository.count()).isEqualTo(1)
    }

    @Test
    fun `세션 완료가 먼저면 완료 상태를 유지하며 회의를 종료한다`() {
        val fixture = saveFixture()
        startMeeting(fixture)
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            clock.instant().plusSeconds(60),
        ).also { it.activate(clock.instant()) }
        sessionJpaRepository.saveAndFlush(session)

        lifecycleHandler.complete(requireNotNull(session.id))
        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        assertThat(sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow().status)
            .isEqualTo(TranscriptionSessionStatus.COMPLETED)
        assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
        assertThat(analysisJobJpaRepository.count()).isEqualTo(1)
    }

    @Test
    fun `READY 전사 세션은 중단하고 종료를 진행한다`() {
        val fixture = saveFixture()
        startMeeting(fixture)
        val ready = sessionJpaRepository.saveAndFlush(
            TranscriptionSession.create(requireNotNull(fixture.note.id), clock.instant().plusSeconds(60)),
        )

        service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))

        val interrupted = sessionJpaRepository.findById(requireNotNull(ready.id)).orElseThrow()
        assertThat(interrupted.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(interrupted.endReason).isEqualTo(TranscriptionSessionEndReason.MEETING_ENDED)
    }

    @Test
    fun `시작자가 아니면 종료를 거부한다`() {
        val fixture = saveFixture()
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        noteJpaRepository.saveAndFlush(fixture.note)
        val other = userJpaRepository.saveAndFlush(
            User("참여자", "${UUID.randomUUID()}@example.com", null, requireNotNull(fixture.workspaceId)),
        )
        memberJpaRepository.saveAndFlush(
            WorkspaceMember(requireNotNull(fixture.workspaceId), requireNotNull(other.id), WorkspaceMemberRole.MEMBER),
        )

        assertThatThrownBy { service(requireNotNull(other.id), requireNotNull(fixture.note.id)) }
            .isInstanceOf(NotMeetingStarterException::class.java)
    }

    @Test
    fun `세션 완료와 회의 종료가 동시에 실행돼도 교착 없이 한 번만 분석 잡을 만든다`() {
        val fixture = saveFixture()
        startMeeting(fixture)
        val session = TranscriptionSession.create(
            requireNotNull(fixture.note.id),
            clock.instant().plusSeconds(60),
        ).also { it.activate(clock.instant()) }
        sessionJpaRepository.saveAndFlush(session)
        val start = CyclicBarrier(2)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val complete = executor.submit(
                Callable {
                    start.await()
                    lifecycleHandler.complete(requireNotNull(session.id))
                },
            )
            val end = executor.submit(
                Callable {
                    start.await()
                    runCatching { service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id)) }
                },
            )

            complete.get(5, TimeUnit.SECONDS)
            val endResult = end.get(5, TimeUnit.SECONDS)

            val completed = sessionJpaRepository.findById(requireNotNull(session.id)).orElseThrow()
            assertThat(completed.status).isEqualTo(TranscriptionSessionStatus.COMPLETED)
            if (endResult.isFailure) {
                assertThat(endResult.exceptionOrNull()).isInstanceOf(ActiveTranscriptionSessionException::class.java)
                assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.PAUSED)
                service(requireNotNull(fixture.user.id), requireNotNull(fixture.note.id))
            }
            assertThat(findNote(fixture).meetingStatus).isEqualTo(MeetingStatus.ENDED)
            assertThat(analysisJobJpaRepository.count()).isEqualTo(1)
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

    private fun startMeeting(fixture: Fixture) {
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        noteJpaRepository.saveAndFlush(fixture.note)
    }

    private fun startAndPause(fixture: Fixture) {
        fixture.note.startMeetingBy(requireNotNull(fixture.user.id))
        fixture.note.pauseMeeting()
        noteJpaRepository.saveAndFlush(fixture.note)
    }

    private fun findNote(fixture: Fixture): Note =
        noteJpaRepository.findById(requireNotNull(fixture.note.id)).orElseThrow()
}
