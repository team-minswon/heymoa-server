package com.heymoa.project.infra.persistence

import com.heymoa.project.domain.Project
import com.heymoa.support.AbstractIntegrationTest
import com.heymoa.support.fixture.Fixtures
import com.heymoa.support.fixture.ProjectStore
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException
import java.time.Instant

class ProjectRepositoryIT(private val projectStore: ProjectStore, private val fixtures: Fixtures) :
    AbstractIntegrationTest() {
    @Test
    fun `존재하지 않는 워크스페이스의 프로젝트는 저장할 수 없다`() {
        assertThatThrownBy {
            projectStore.saveAndFlush(Project.create("0HZX2K7M9Q4AB", "제품 출시"))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }

    @Test
    fun `저장하면 id 와 감사 시각이 채워진 모델을 돌려주고 넘긴 모델은 그대로다`() {
        val workspace = fixtures.workspace()
        val draft = Project.create(requireNotNull(workspace.id), "제품 출시")

        val saved = projectStore.save(draft)

        assertThat(draft.id).isNull()
        assertThat(draft.createdAt).isEqualTo(Instant.EPOCH)
        assertThat(saved.id).isNotNull()
        assertThat(saved.createdAt).isAfter(Instant.EPOCH)
    }

    @Test
    fun `바꾼 프로젝트는 저장해야 설명 판과 승인 판이 반영된다`() {
        val project = fixtures.project(fixtures.workspace())

        project.update(project.name, "새 설명")
        project.advanceApproval()
        assertThat(projectStore.findById(requireNotNull(project.id))?.descriptionRevision).isZero()
        projectStore.save(project)

        val read = requireNotNull(projectStore.findById(requireNotNull(project.id)))
        assertThat(read.description).isEqualTo("새 설명")
        assertThat(read.descriptionRevision).isEqualTo(1)
        assertThat(read.approvalVersion).isEqualTo(1)
    }
}
