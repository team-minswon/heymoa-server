package com.heymoa.note.infra.persistence

import com.heymoa.note.domain.Note
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException

class NoteRepositoryIT(
    private val noteJpaRepository: NoteJpaRepository,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `노트는 프로젝트 외래 키와 열세 자리 TSID를 가진다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val project = projectJpaRepository.saveAndFlush(
            Project.create(requireNotNull(workspace.id), "출시"),
        )
        val note = noteJpaRepository.saveAndFlush(
            Note.create(requireNotNull(project.id), "회의"),
        )

        assertThat(note.id).hasSize(13)
        assertThat(note.projectId).isEqualTo(project.id)
    }

    @Test
    fun `존재하지 않는 프로젝트의 노트는 저장할 수 없다`() {
        assertThatThrownBy {
            noteJpaRepository.saveAndFlush(Note.create("0HZX2K7M9Q4AB", "회의"))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }
}
