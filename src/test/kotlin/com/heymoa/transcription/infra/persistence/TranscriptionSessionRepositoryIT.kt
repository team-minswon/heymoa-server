package com.heymoa.transcription.infra.persistence

import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.transcription.domain.TranscriptionSession
import com.heymoa.transcription.domain.TranscriptionSessionStatus
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant

class TranscriptionSessionRepositoryIT(
    private val sessionJpaRepository: TranscriptionSessionJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `전사 세션은 노트 외래 키와 상태 및 열세 자리 TSID를 가진다`() {
        val note = saveNote()
        val session = sessionJpaRepository.saveAndFlush(ready(requireNotNull(note.id)))

        assertThat(session.id).hasSize(13)
        assertThat(session.noteId).isEqualTo(note.id)
        assertThat(session.status).isEqualTo(TranscriptionSessionStatus.READY)
    }

    @Test
    fun `한 노트에는 하나의 열린 세션만 저장할 수 있다`() {
        val note = saveNote()
        sessionJpaRepository.saveAndFlush(ready(requireNotNull(note.id)))

        assertThatThrownBy {
            sessionJpaRepository.saveAndFlush(ready(requireNotNull(note.id)))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    private fun saveNote(): Note {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        return noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))
    }

    private fun ready(noteId: String): TranscriptionSession = TranscriptionSession.create(
        noteId,
        "audio/webm",
        48_000,
        1,
        Instant.parse("2026-07-13T00:01:00Z"),
    )
}
