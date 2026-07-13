package com.heymoa.project.infra.persistence

import com.heymoa.project.application.ProjectQueryDao
import com.heymoa.project.domain.Project
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test

class ProjectQueryDaoIT(
    private val projectQueryDao: ProjectQueryDao,
    private val projectJpaRepository: ProjectJpaRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) : AbstractIntegrationTest() {
    @Test
    fun `워크스페이스 프로젝트만 최신순으로 조회한다`() {
        val firstWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("첫 번째"))
        val secondWorkspace = workspaceJpaRepository.saveAndFlush(Workspace.create("두 번째"))
        val old = projectJpaRepository.saveAndFlush(
            Project.create(requireNotNull(firstWorkspace.id), "이전 프로젝트"),
        )
        val latest = projectJpaRepository.saveAndFlush(
            Project.create(requireNotNull(firstWorkspace.id), "최신 프로젝트"),
        )
        projectJpaRepository.saveAndFlush(
            Project.create(requireNotNull(secondWorkspace.id), "노출 금지"),
        )

        val result = projectQueryDao.findAllByWorkspaceId(requireNotNull(firstWorkspace.id))

        assertThat(result.map { it.projectId }).containsExactly(latest.id, old.id)
    }

    @Test
    fun `워크스페이스와 프로젝트 ID가 모두 일치할 때만 상세를 조회한다`() {
        val workspace = workspaceJpaRepository.saveAndFlush(Workspace.create("제품팀"))
        val other = workspaceJpaRepository.saveAndFlush(Workspace.create("다른 팀"))
        val project = projectJpaRepository.saveAndFlush(
            Project.create(requireNotNull(workspace.id), "제품 출시"),
        )

        assertThat(
            projectQueryDao.findByWorkspaceIdAndProjectId(
                requireNotNull(workspace.id),
                requireNotNull(project.id),
            ),
        ).isNotNull
        assertThat(
            projectQueryDao.findByWorkspaceIdAndProjectId(
                requireNotNull(other.id),
                requireNotNull(project.id),
            ),
        ).isNull()
    }
}
