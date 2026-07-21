package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.AnalysisJobRepository
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.springframework.transaction.annotation.Transactional

class AnalysisJobRepositoryIT(
    private val repository: AnalysisJobRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    @Transactional
    fun `findByIdForUpdate로 잡을 조회한다`() {
        val noteId = saveNoteFixture()
        val saved = repository.save(AnalysisJob.create(noteId))

        val found = repository.findByIdForUpdate(requireNotNull(saved.id))

        assertThat(found).isNotNull
        assertThat(found?.noteId).isEqualTo(noteId)
    }

    @Test
    fun `findLatestByNoteId는 가장 최근 잡을 반환한다`() {
        val noteId = saveNoteFixture()
        repository.save(AnalysisJob.create(noteId))
        val newer = repository.save(AnalysisJob.create(noteId))

        val latest = repository.findLatestByNoteId(noteId)

        assertThat(latest?.id).isEqualTo(newer.id)
    }

    @Test
    fun `잡이 없으면 findLatestByNoteId는 null을 반환한다`() {
        val noteId = saveNoteFixture()

        assertThat(repository.findLatestByNoteId(noteId)).isNull()
    }

    private fun saveNoteFixture(): String {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        val note = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))
        return requireNotNull(note.id)
    }
}
