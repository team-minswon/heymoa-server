package com.heymoa.project.infra.persistence

import com.heymoa.project.domain.Project
import com.heymoa.support.AbstractIntegrationTest
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.Test
import org.springframework.dao.DataIntegrityViolationException

class ProjectRepositoryIT(private val projectJpaRepository: ProjectJpaRepository) : AbstractIntegrationTest() {
    @Test
    fun `존재하지 않는 워크스페이스의 프로젝트는 저장할 수 없다`() {
        assertThatThrownBy {
            projectJpaRepository.saveAndFlush(Project.create("0HZX2K7M9Q4AB", "제품 출시"))
        }.isInstanceOf(DataIntegrityViolationException::class.java)
    }
}
