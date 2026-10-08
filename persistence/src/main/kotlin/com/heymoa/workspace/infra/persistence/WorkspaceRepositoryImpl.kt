package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.WorkspaceRepository
import com.heymoa.workspace.domain.Workspace
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class WorkspaceRepositoryImpl(private val workspaceJpaRepository: WorkspaceJpaRepository) : WorkspaceRepository {
    /** id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 값을 반영한다. 반환값은 id 와 감사 시각이 채워진 모델이다. */
    override fun save(workspace: Workspace): Workspace {
        val entity = workspace.id
            ?.let { id -> requireNotNull(workspaceJpaRepository.findByIdOrNull(id)) { "워크스페이스가 없습니다: id=$id" } }
            ?.also { it.reflect(workspace) }
            ?: WorkspaceEntity.from(workspace)
        return workspaceJpaRepository.save(entity).toDomain()
    }

    override fun findById(id: String): Workspace? = workspaceJpaRepository.findByIdOrNull(id)?.toDomain()

    override fun findByIdForUpdate(id: String): Workspace? = workspaceJpaRepository.findByIdForUpdate(id)?.toDomain()
}
