package com.heymoa.support.fixture

import com.heymoa.workspace.application.WorkspaceRepository
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.infra.persistence.WorkspaceJpaRepository
import org.springframework.stereotype.Component
import java.util.Optional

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
