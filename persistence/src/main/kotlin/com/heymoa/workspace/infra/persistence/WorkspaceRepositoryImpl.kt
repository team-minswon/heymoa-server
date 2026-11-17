package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.WorkspaceRepository
import com.heymoa.workspace.domain.Workspace
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class WorkspaceRepositoryImpl(private val workspaceJpaRepository: WorkspaceJpaRepository) : WorkspaceRepository {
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
