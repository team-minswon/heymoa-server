package com.heymoa.support.fixture

import com.heymoa.project.application.ProjectRepository
import com.heymoa.project.domain.Project
import com.heymoa.project.infra.persistence.ProjectJpaRepository
import org.springframework.stereotype.Component

/**
 * 테스트 준비·확인 코드가 프로젝트를 저장하고 읽는 자리다(APP-991). 모델은 JPA 를 모르므로 Spring Data 저장소를 직접 부르지
 * 않고 포트([ProjectRepository])를 거친다 — 포트에 없는 존재 확인·flush 만 영속 저장소를 쓴다.
 *
 * **`save`·`saveAndFlush` 는 저장된 모델을 돌려준다.** 넘긴 인스턴스에는 id 가 채워지지 않으니 저장 뒤에 id 가 필요하면 반환값을 쓴다.
 */
@Component
class ProjectStore(
    private val projectRepository: ProjectRepository,
    private val projectJpaRepository: ProjectJpaRepository,
) {
    fun save(project: Project): Project = projectRepository.save(project)

    fun saveAndFlush(project: Project): Project = projectRepository.save(project).also { projectJpaRepository.flush() }

    fun findById(id: String): Project? = projectRepository.findById(id)

    /**
     * 프로젝트 행을 잠근 뒤 승인 판을 하나 올리고 저장한다. 모델은 변경 감지로 저장되지 않으므로 올린 뒤 저장까지 한다.
     * 부르는 쪽 트랜잭션 안에서 불러야 잠금이 의미가 있다.
     */
    fun advanceApproval(projectId: String, workspaceId: String): Project = projectRepository.save(
        requireNotNull(projectRepository.findByIdAndWorkspaceIdForUpdate(projectId, workspaceId)).apply {
            advanceApproval()
        },
    )

    fun existsById(id: String): Boolean = projectJpaRepository.existsById(id)
}
