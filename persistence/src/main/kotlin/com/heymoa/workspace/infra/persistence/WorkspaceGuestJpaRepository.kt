package com.heymoa.workspace.infra.persistence

import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface WorkspaceGuestJpaRepository : JpaRepository<WorkspaceGuestEntity, String> {
    fun findAllByWorkspaceIdAndIdIn(workspaceId: String, guestIds: Collection<String>): List<WorkspaceGuestEntity>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from WorkspaceGuestEntity g where g.id = :id")
    fun findByIdForUpdate(id: String): WorkspaceGuestEntity?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    // `in` 은 입력·결과 순서를 보장하지 않아 `order by` 를 둡니다. 겹치는 두 요청이 다른 순서로 잠그면 교착합니다.
    @Query("select g from WorkspaceGuestEntity g where g.workspaceId = :workspaceId and g.id in :ids order by g.id")
    fun findAllByWorkspaceIdAndIdInForUpdate(workspaceId: String, ids: Collection<String>): List<WorkspaceGuestEntity>
}
