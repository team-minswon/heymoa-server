package com.heymoa.transcription.application

import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.transcription.application.dto.PersistFinalTranscriptCommand
import com.heymoa.transcription.application.exception.TranscriptionSessionNotActiveException
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.infra.persistence.TranscriptSegmentJpaRepository
import com.heymoa.transcription.infra.persistence.TranscriptionSessionJpaRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant

class PersistFinalTranscriptHandlerIT(
    private val handler: PersistFinalTranscriptHandler,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val segmentJpaRepository: TranscriptSegmentJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `ACTIVE 세션에 확정 전사를 저장한다`() {
        val session = saveSession(active = true)

        val result = handler(command(requireNotNull(session.id), 1))

        assertThat(result.sequence).isEqualTo(1)
        assertThat(segmentJpaRepository.findById(result.segmentId)).isPresent
    }

    @Test
    fun `ACTIVE가 아닌 세션에는 확정 전사를 저장하지 않는다`() {
        val session = saveSession(active = false)

        assertThatThrownBy { handler(command(requireNotNull(session.id), 1)) }
            .isInstanceOf(TranscriptionSessionNotActiveException::class.java)
        assertThat(segmentJpaRepository.count()).isZero()
    }

    @Test
    fun `같은 세션 sequence 중복을 거부한다`() {
        val session = saveSession(active = true)
        handler(command(requireNotNull(session.id), 1))

        assertThatThrownBy { handler(command(requireNotNull(session.id), 1)) }
            .isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun saveSession(active: Boolean): TranscriptionSession {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        val note = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))
        val now = Instant.parse("2026-07-13T00:00:00Z")
        val session = TranscriptionSession.create(requireNotNull(note.id), "audio/webm", 48_000, 1, now.plusSeconds(60))
        if (active) session.activate(now)
        return sessionJpaRepository.saveAndFlush(session)
    }

    private fun command(sessionId: String, sequence: Long) = PersistFinalTranscriptCommand(
        sessionId,
        sequence,
        " 확정 전사 ",
        0,
        1000,
    )
}
