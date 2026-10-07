package com.heymoa.integration.infra.persistence

import com.heymoa.integration.application.ToolConnectionRepository
import com.heymoa.integration.domain.ToolConnection
import com.heymoa.shared.domain.ToolProvider
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class ToolConnectionRepositoryImpl(private val jpaRepository: ToolConnectionJpaRepository) : ToolConnectionRepository {
    /**
     * id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 값만 반영한다. 반환값은 id 와 감사 시각이 채워진 모델이다.
     * 읽어 오는 행이 `findByWorkspaceIdAndProviderForUpdate` 로 이미 잠겨 영속 컨텍스트에 있으면 그 인스턴스를 그대로 갱신한다.
     */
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
