package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.WorkspaceTermRepository
import com.heymoa.workspace.domain.WorkspaceTerm
import org.springframework.stereotype.Repository

@Repository
class WorkspaceTermRepositoryImpl(private val jpaRepository: WorkspaceTermJpaRepository) : WorkspaceTermRepository {
    override fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceTerm> =
        jpaRepository.findAllByWorkspaceIdOrderByIdAsc(workspaceId).map { it.toDomain() }

    override fun findByWorkspaceIdAndKey(workspaceId: String, key: String): WorkspaceTerm? =
        jpaRepository.findByWorkspaceIdAndNormalizedTerm(workspaceId, key)?.toDomain()

    override fun countByWorkspaceId(workspaceId: String): Int = jpaRepository.countByWorkspaceId(workspaceId)

    override fun save(term: WorkspaceTerm): WorkspaceTerm =
        jpaRepository.save(WorkspaceTermEntity.from(term)).toDomain()

    override fun deleteByIdAndWorkspaceId(id: String, workspaceId: String) =
        jpaRepository.deleteByIdAndWorkspaceId(id, workspaceId)
}
