package com.heymoa.project.infra.persistence

import com.heymoa.project.domain.Project
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface ProjectJpaRepository : JpaRepository<Project, String> {
    fun findByIdAndWorkspaceId(id: String, workspaceId: String): Project?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query(
        "select p from Project p where p.id = :id and p.workspaceId = :workspaceId",
    )
    fun findByIdAndWorkspaceIdForUpdate(id: String, workspaceId: String): Project?
}
