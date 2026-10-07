package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.domain.Workspace
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface WorkspaceJpaRepository : JpaRepository<Workspace, String> {
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select w from Workspace w where w.id = :id")
    fun findByIdForUpdate(id: String): Workspace?
}
