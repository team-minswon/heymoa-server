package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.WorkspaceRepository
import com.heymoa.workspace.domain.Workspace
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class WorkspaceRepositoryImpl(private val workspaceJpaRepository: WorkspaceJpaRepository) : WorkspaceRepository {
    override fun save(workspace: Workspace): Workspace = workspaceJpaRepository.save(workspace)

    override fun findById(id: String): Workspace? = workspaceJpaRepository.findByIdOrNull(id)
}
