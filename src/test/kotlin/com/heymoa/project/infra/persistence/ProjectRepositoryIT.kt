package com.heymoa.project.infra.persistence

import com.heymoa.project.domain.Project
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException

class ProjectRepositoryIT(
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `프로젝트는 열세 자리 TSID와 워크스페이스 외래 키를 가진다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val project = projectJpaRepository.saveAndFlush(
            Project.create(requireNotNull(workspace.id), "제품 출시"),
        )

        assertThat(project.id).hasSize(13)
        assertThat(project.workspaceId).isEqualTo(workspace.id)
    }

    @Test
    fun `존재하지 않는 워크스페이스의 프로젝트는 저장할 수 없다`() {
        assertThatThrownBy {
            projectJpaRepository.saveAndFlush(Project.create("0HZX2K7M9Q4AB", "제품 출시"))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }
}
