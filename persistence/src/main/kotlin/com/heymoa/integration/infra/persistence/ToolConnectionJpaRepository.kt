package com.heymoa.integration.infra.persistence

import com.heymoa.shared.domain.ToolProvider
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface ToolConnectionJpaRepository : JpaRepository<ToolConnectionEntity, String> {
    fun findByWorkspaceIdAndProvider(workspaceId: String, provider: ToolProvider): ToolConnectionEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from ToolConnectionEntity c where c.workspaceId = :workspaceId and c.provider = :provider")
    fun findByWorkspaceIdAndProviderForUpdate(workspaceId: String, provider: ToolProvider): ToolConnectionEntity?

    fun deleteByWorkspaceIdAndProvider(workspaceId: String, provider: ToolProvider): Long

    fun deleteByWorkspaceIdAndConnectedByUserId(
        workspaceId: String,
        connectedByUserId: String,
    ): List<ToolConnectionEntity>
}
