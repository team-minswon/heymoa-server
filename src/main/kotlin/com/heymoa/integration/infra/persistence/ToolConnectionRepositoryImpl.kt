package com.heymoa.integration.infra.persistence

import com.heymoa.integration.application.ToolConnectionRepository
import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.domain.ToolProvider
import org.springframework.stereotype.Repository

@Repository
class ToolConnectionRepositoryImpl(private val jpaRepository: ToolConnectionJpaRepository) : ToolConnectionRepository {
    override fun save(connection: ToolConnection): ToolConnection = jpaRepository.save(connection)

    override fun findByWorkspaceIdAndProvider(workspaceId: String, provider: ToolProvider): ToolConnection? =
        jpaRepository.findByWorkspaceIdAndProvider(workspaceId, provider)

    override fun findByWorkspaceIdAndProviderForUpdate(workspaceId: String, provider: ToolProvider): ToolConnection? =
        jpaRepository.findByWorkspaceIdAndProviderForUpdate(workspaceId, provider)

    override fun deleteByWorkspaceIdAndProvider(workspaceId: String, provider: ToolProvider): Boolean =
        jpaRepository.deleteByWorkspaceIdAndProvider(workspaceId, provider) > 0

    override fun deleteByWorkspaceIdAndConnectedByUserId(
        workspaceId: String,
        connectedByUserId: String,
    ): List<ToolProvider> =
        jpaRepository.deleteByWorkspaceIdAndConnectedByUserId(workspaceId, connectedByUserId).map { it.provider }
}
