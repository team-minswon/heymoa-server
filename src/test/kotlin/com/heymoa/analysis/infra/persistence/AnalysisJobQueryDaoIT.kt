package com.heymoa.analysis.infra.persistence

import com.heymoa.analysis.application.AnalysisJobQueryDao
import com.heymoa.analysis.domain.AnalysisJob
import com.heymoa.analysis.domain.AnalysisJobStatus
import com.heymoa.note.domain.Note
import com.heymoa.note.infra.persistence.NoteJpaRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class AnalysisJobQueryDaoIT(
    private val queryDao: AnalysisJobQueryDao,
    private val analysisJobJpaRepository: AnalysisJobJpaRepository,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `가장 최근 잡 결과를 반환한다`() {
        val noteId = saveNoteFixture()
        analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(noteId))
        val newer = analysisJobJpaRepository.saveAndFlush(AnalysisJob.create(noteId))

        val latest = queryDao.findLatestResultByNoteId(noteId)

        assertThat(latest?.analysisId).isEqualTo(newer.id)
        assertThat(latest?.status).isEqualTo(AnalysisJobStatus.PENDING)
    }

    @Test
    fun `잡이 없으면 null을 반환한다`() {
        val noteId = saveNoteFixture()

        assertThat(queryDao.findLatestResultByNoteId(noteId)).isNull()
    }

    private fun saveNoteFixture(): String {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val project = projectJpaRepository.saveAndFlush(Project.create(requireNotNull(workspace.id), "출시"))
        val note = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "회의"))
        return requireNotNull(note.id)
    }
}
