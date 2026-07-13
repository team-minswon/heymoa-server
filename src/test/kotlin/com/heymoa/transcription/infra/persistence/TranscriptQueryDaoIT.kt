package com.heymoa.transcription.infra.persistence

import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.transcription.application.TranscriptQueryDao
import com.heymoa.transcription.domain.TranscriptSegment
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import java.time.Instant

class TranscriptQueryDaoIT(
    private val transcriptQueryDao: TranscriptQueryDao,
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val segmentJpaRepository: TranscriptSegmentJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `노트의 여러 세션 전사를 세션과 순서대로 조회한다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        val note = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))
        val other = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "다른 회의"))
        val firstSession = saveCompletedSession(requireNotNull(note.id), Instant.parse("2026-07-13T00:00:00Z"))
        val secondSession = saveCompletedSession(requireNotNull(note.id), Instant.parse("2026-07-13T00:01:00Z"))
        val otherSession = saveCompletedSession(requireNotNull(other.id), Instant.parse("2026-07-13T00:02:00Z"))
        segmentJpaRepository.saveAndFlush(TranscriptSegment.create(requireNotNull(firstSession.id), 2, "둘", null, null))
        segmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(requireNotNull(firstSession.id), 1, "하나", null, null),
        )
        segmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(requireNotNull(secondSession.id), 1, "셋", null, null),
        )
        segmentJpaRepository.saveAndFlush(
            TranscriptSegment.create(requireNotNull(otherSession.id), 1, "제외", null, null),
        )

        val transcript = transcriptQueryDao.findAllByNoteId(requireNotNull(note.id))

        assertThat(transcript.map { it.text }).containsExactly("하나", "둘", "셋")
    }

    private fun saveCompletedSession(noteId: String, startedAt: Instant): TranscriptionSession {
        val session = TranscriptionSession.create(noteId, "audio/webm", 48_000, 1, startedAt.plusSeconds(60))
        session.activate(startedAt)
        session.complete(startedAt.plusSeconds(10))
        return sessionJpaRepository.saveAndFlush(session)
    }
}
