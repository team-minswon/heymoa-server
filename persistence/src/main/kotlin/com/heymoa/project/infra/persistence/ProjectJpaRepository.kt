package com.heymoa.project.infra.persistence

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface ProjectJpaRepository : JpaRepository<ProjectEntity, String> {
    fun findByIdAndWorkspaceId(id: String, workspaceId: String): ProjectEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        "select p from ProjectEntity p where p.id = :id and p.workspaceId = :workspaceId",
    )
    fun findByIdAndWorkspaceIdForUpdate(id: String, workspaceId: String): ProjectEntity?

    @Lock(LockModeType.PESSIMISTIC_READ)
    @Query("select p from ProjectEntity p where p.id = :id")
    fun findByIdForShare(id: String): ProjectEntity?
}
