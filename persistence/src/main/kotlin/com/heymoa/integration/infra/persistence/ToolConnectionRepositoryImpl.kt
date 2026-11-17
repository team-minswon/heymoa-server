package com.heymoa.integration.infra.persistence

import com.heymoa.integration.application.ToolConnectionRepository
import com.heymoa.integration.domain.ToolConnection
import com.heymoa.shared.domain.ToolProvider
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class ToolConnectionRepositoryImpl(private val jpaRepository: ToolConnectionJpaRepository) : ToolConnectionRepository {
    override fun save(connection: ToolConnection): ToolConnection {
        val entity = connection.id
            ?.let { id -> requireNotNull(jpaRepository.findByIdOrNull(id)) { "도구 연결이 없습니다: id=$id" } }
            ?.also { it.reflect(connection) }
            ?: ToolConnectionEntity.from(connection)
        return jpaRepository.save(entity).toDomain()
    }

    override fun findByWorkspaceIdAndProvider(workspaceId: String, provider: ToolProvider): ToolConnection? =
        jpaRepository.findByWorkspaceIdAndProvider(workspaceId, provider)?.toDomain()

    override fun findByWorkspaceIdAndProviderForUpdate(workspaceId: String, provider: ToolProvider): ToolConnection? =
        jpaRepository.findByWorkspaceIdAndProviderForUpdate(workspaceId, provider)?.toDomain()

    override fun deleteByWorkspaceIdAndProvider(workspaceId: String, provider: ToolProvider): Boolean =
        jpaRepository.deleteByWorkspaceIdAndProvider(workspaceId, provider) > 0

    override fun deleteByWorkspaceIdAndConnectedByUserId(
        workspaceId: String,
        connectedByUserId: String,
    ): List<ToolProvider> =
        jpaRepository.deleteByWorkspaceIdAndConnectedByUserId(workspaceId, connectedByUserId).map { it.provider }
}
