package com.heymoa.transcription.application

import com.heymoa.note.application.event.NoteRecordingStoppedEvent
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionEndReason
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.DefaultApplicationArguments
import org.springframework.test.context.event.ApplicationEvents
import org.springframework.test.context.event.RecordApplicationEvents
import java.time.Clock

@RecordApplicationEvents
class RecoverTranscriptionSessionsHandlerIT(
    private val handler: RecoverTranscriptionSessionsHandler,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
    private val clock: Clock,
) : AbstractIntegrationTest() {
    @Autowired
    private lateinit var applicationEvents: ApplicationEvents

    @Test
    fun `서버 시작 복구는 남은 READY와 ACTIVE를 내부 오류로 중단한다`() {
        val notes = saveNotes(3)
        val ready = saveSession(notes[0])
        val active = saveSession(notes[1]).also {
            it.activate(clock.instant())
            sessionJpaRepository.saveAndFlush(it)
        }
        val completed = saveSession(notes[2]).also {
            it.activate(clock.instant())
            it.complete(clock.instant())
            sessionJpaRepository.saveAndFlush(it)
        }

        handler.run(DefaultApplicationArguments())

        assertInterrupted(requireNotNull(ready.id))
        assertInterrupted(requireNotNull(active.id))
        assertThat(find(requireNotNull(completed.id)).status).isEqualTo(TranscriptionSessionStatus.COMPLETED)
        assertThat(applicationEvents.stream(NoteRecordingStoppedEvent::class.java).map { it.noteId })
            .containsExactly(active.noteId)
    }

    private fun saveNotes(count: Int): List<Note> {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        return (1..count).map {
            noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의 $it"))
        }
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
}
