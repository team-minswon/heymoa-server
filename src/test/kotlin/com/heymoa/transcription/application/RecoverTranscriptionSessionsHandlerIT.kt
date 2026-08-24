package com.heymoa.transcription.application

import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.MeetingStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.transcription.domain.CaptureContract
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.heymoa.user.domain.User
import com.heymoa.user.infra.persistence.UserJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.DefaultApplicationArguments
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import java.time.Clock
import java.util.UUID

@RecordApplicationEvents
class RecoverTranscriptionSessionsHandlerIT(
    private val handler: RecoverTranscriptionSessionsHandler,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val userJpaRepository: UserJpaRepository,
    private val clock: Clock,
) : AbstractIntegrationTest() {
    @Autowired
    private lateinit var applicationEvents: ApplicationEvents

    @Test
    fun `서버 시작 복구는 남은 READY와 ACTIVE를 내부 오류로 중단한다`() {
        val fixture = saveStartedNotes(3)
        val notes = fixture.notes
        val ready = saveSession(notes[0])
        val active = saveSession(notes[1]).also {
            it.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
            sessionJpaRepository.saveAndFlush(it)
        }
        val completed = saveSession(notes[2]).also {
            it.activate(clock.instant(), 0, CaptureContract.SAMPLE_RATE, CaptureContract.CHANNEL_COUNT)
            it.complete(clock.instant())
            sessionJpaRepository.saveAndFlush(it)
        }

        handler.run(DefaultApplicationArguments())

        assertInterrupted(requireNotNull(ready.id))
        assertInterrupted(requireNotNull(active.id))
        assertThat(findNote(notes[0]).meetingStatus).isEqualTo(MeetingStatus.PAUSED)
        assertThat(findNote(notes[1]).meetingStatus).isEqualTo(MeetingStatus.PAUSED)
        assertThat(findNote(notes[2]).meetingStatus).isEqualTo(MeetingStatus.IN_PROGRESS)
        assertThat(find(requireNotNull(completed.id)).status).isEqualTo(TranscriptionSessionStatus.COMPLETED)
        assertThat(applicationEvents.stream(NoteRecordingStoppedEvent::class.java).map { it.noteId })
            .containsExactly(active.noteId)
    }

    @Test
    fun `종료된 회의의 열린 세션은 복구 콜백이 변경하지 않는다`() {
        val fixture = saveStartedNotes(1)
        val note = fixture.notes.single()
        note.endMeetingBy(fixture.starterId, clock.instant())
        noteJpaRepository.saveAndFlush(note)
        val ready = saveSession(note)

        handler.run(DefaultApplicationArguments())

        assertThat(findNote(note).meetingStatus).isEqualTo(MeetingStatus.ENDED)
        assertThat(find(requireNotNull(ready.id)).status).isEqualTo(TranscriptionSessionStatus.READY)
    }

    private data class Fixture(val notes: List<Note>, val starterId: String)

    private fun saveStartedNotes(count: Int): Fixture {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val user = userJpaRepository.saveAndFlush(
            User("테스트", "${UUID.randomUUID()}@example.com", null),
        )
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        val notes = (1..count).map {
            Note.create(requireNotNull(project.id), "회의 $it").also { note ->
                note.startMeetingBy(requireNotNull(user.id))
            }
        }
        return Fixture(noteJpaRepository.saveAllAndFlush(notes), requireNotNull(user.id))
    }

    private fun saveSession(note: Note): TranscriptionSession = sessionJpaRepository.saveAndFlush(
        TranscriptionSession.create(requireNotNull(note.id), clock.instant().plusSeconds(60)),
    )

    private fun assertInterrupted(id: String) {
        val session = find(id)
        assertThat(session.status).isEqualTo(TranscriptionSessionStatus.INTERRUPTED)
        assertThat(session.endReason).isEqualTo(TranscriptionSessionEndReason.INTERNAL_ERROR)
        assertThat(session.endedAt).isNotNull()
    }

    private fun find(id: String): TranscriptionSession = sessionJpaRepository.findById(id).orElseThrow()

    private fun findNote(note: Note): Note = noteJpaRepository.findById(requireNotNull(note.id)).orElseThrow()
}
