package com.heymoa.integration.infra.persistence

import com.heymoa.integration.application.ToolConnectionRepository
import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.domain.ToolProvider
import org.springframework.stereotype.Repository

@Repository
class ToolConnectionRepositoryImpl(private val jpaRepository: ToolConnectionJpaRepository) : ToolConnectionRepository {
    override fun save(connection: ToolConnection): ToolConnection = jpaRepository.save(connection)

    override fun findByUserIdAndProvider(userId: String, provider: ToolProvider): ToolConnection? =
        jpaRepository.findByUserIdAndProvider(userId, provider)

    override fun findByUserIdAndProviderForUpdate(userId: String, provider: ToolProvider): ToolConnection? =
        jpaRepository.findByUserIdAndProviderForUpdate(userId, provider)

    override fun deleteByUserIdAndProvider(userId: String, provider: ToolProvider): Boolean =
        jpaRepository.deleteByUserIdAndProvider(userId, provider) > 0
}
