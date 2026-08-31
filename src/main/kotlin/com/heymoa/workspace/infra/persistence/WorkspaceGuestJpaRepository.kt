package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.domain.WorkspaceGuest
import jakarta.persistence.LockModeType
import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Lock
import org.springframework.data.jpa.repository.Query

interface WorkspaceGuestJpaRepository : JpaRepository<WorkspaceGuest, String> {
    fun findAllByWorkspaceIdAndIdIn(workspaceId: String, guestIds: Collection<String>): List<WorkspaceGuest>

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select g from WorkspaceGuest g where g.id = :id")
    fun findByIdForUpdate(id: String): WorkspaceGuest?

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    // **`order by` 를 쿼리에 둔다.** `in` 의 입력 순서도 결과 순서도 보장되지 않아, 겹치는
    // 임시 참여자 둘을 잠그는 두 요청이 서로 다른 순서로 잡으면 물린다. 노트 쪽과 같은 이유다.
    @Query("select g from WorkspaceGuest g where g.workspaceId = :workspaceId and g.id in :ids order by g.id")
    fun findAllByWorkspaceIdAndIdInForUpdate(workspaceId: String, ids: Collection<String>): List<WorkspaceGuest>
}
