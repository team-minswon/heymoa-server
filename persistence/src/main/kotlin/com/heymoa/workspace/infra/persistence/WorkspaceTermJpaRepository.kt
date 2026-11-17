package com.heymoa.workspace.infra.persistence

import org.springframework.data.jpa.repository.JpaRepository
import org.springframework.data.jpa.repository.Modifying
import org.springframework.data.jpa.repository.Query

interface WorkspaceTermJpaRepository : JpaRepository<WorkspaceTermEntity, String> {
    fun findAllByWorkspaceIdOrderByIdAsc(workspaceId: String): List<WorkspaceTermEntity>

    fun findByWorkspaceIdAndNormalizedTerm(workspaceId: String, normalizedTerm: String): WorkspaceTermEntity?

    fun countByWorkspaceId(workspaceId: String): Int

    /** 파생 삭제는 읽고 지워서 같은 행을 동시에 지우면 뒤 요청이 낙관적 잠금 실패(409)가 됩니다. 한 문장으로 지워 0행도 성공입니다. */
    @Modifying
    @Query("delete from WorkspaceTermEntity t where t.id = :id and t.workspaceId = :workspaceId")
    fun deleteByIdAndWorkspaceId(id: String, workspaceId: String)
}
