package com.heymoa.note.infra.persistence

import com.heymoa.note.application.NoteQueryDao
import com.heymoa.note.domain.Note
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class NoteQueryDaoIT(
    private val noteQueryDao: NoteQueryDao,
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `프로젝트의 노트를 최신순으로 조회하고 다른 프로젝트 노트는 제외한다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val workspaceId = requireNotNull(workspace.id)
        val project = projectJpaRepository.saveAndFlush(Project.create(workspaceId, "출시"))
        val otherProject = projectJpaRepository.saveAndFlush(Project.create(workspaceId, "운영"))
        val first = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "첫 회의"))
        val second = noteJpaRepository.saveAndFlush(Note.create(requireNotNull(project.id), "둘째 회의"))
        noteJpaRepository.saveAndFlush(Note.create(requireNotNull(otherProject.id), "다른 회의"))

        val notes = noteQueryDao.findAllByProjectId(requireNotNull(project.id))

        assertThat(notes.map { it.noteId }).containsExactly(second.id, first.id)
        assertThat(notes.map { it.title }).containsExactly("둘째 회의", "첫 회의")
    }
}
