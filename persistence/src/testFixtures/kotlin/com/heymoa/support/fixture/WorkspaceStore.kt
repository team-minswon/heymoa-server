package com.heymoa.support.fixture

import com.heymoa.workspace.application.WorkspaceRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.springframework.stereotype.Component
import java.util.Optional

/**
 * 테스트 준비·확인 코드가 워크스페이스를 저장하고 읽는 자리다(APP-997). 모델은 JPA 를 모르므로 Spring Data 저장소를 직접 부르지
 * 않고 포트([WorkspaceRepository])를 거친다 — 포트에 없는 개수·전체 조회·flush 만 영속 저장소를 쓴다.
 *
 * **`save`·`saveAndFlush` 는 저장된 모델을 돌려준다.** 넘긴 인스턴스에는 id 가 채워지지 않으니 저장 뒤에 id 가 필요하면 반환값을 쓴다.
 */
@Component
class WorkspaceStore(
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceJpaRepository: WorkspaceJpaRepository,
) {
    fun save(workspace: Workspace): Workspace = workspaceRepository.save(workspace)

    fun saveAndFlush(workspace: Workspace): Workspace =
        workspaceRepository.save(workspace).also { workspaceJpaRepository.flush() }

    fun findById(id: String): Optional<Workspace> = Optional.ofNullable(workspaceRepository.findById(id))

    fun findAll(): List<Workspace> = workspaceJpaRepository.findAll().map { it.toDomain() }

    fun count(): Long = workspaceJpaRepository.count()
}
