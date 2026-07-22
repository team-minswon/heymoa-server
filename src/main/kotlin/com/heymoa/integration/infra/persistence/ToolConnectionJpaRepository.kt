package com.heymoa.integration.infra.persistence

import com.heymoa.integration.domain.ToolConnection
import com.heymoa.integration.domain.ToolProvider
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface ToolConnectionJpaRepository : JpaRepository<ToolConnection, String> {
    fun findByUserIdAndProvider(userId: String, provider: ToolProvider): ToolConnection?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from ToolConnection c where c.userId = :userId and c.provider = :provider")
    fun findByUserIdAndProviderForUpdate(userId: String, provider: ToolProvider): ToolConnection?

    fun deleteByUserIdAndProvider(userId: String, provider: ToolProvider): Long
}
