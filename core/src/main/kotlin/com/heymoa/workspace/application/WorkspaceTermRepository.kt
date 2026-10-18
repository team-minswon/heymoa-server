package com.heymoa.workspace.application

import com.heymoa.workspace.domain.WorkspaceTerm

interface WorkspaceTermRepository {
    /** 더한 순서(id 순)로 돌려준다. */
    fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceTerm>

    /** [key] 는 [WorkspaceTerm.key] 다. */
    fun findByWorkspaceIdAndKey(workspaceId: String, key: String): WorkspaceTerm?

    fun countByWorkspaceId(workspaceId: String): Int

    fun save(term: WorkspaceTerm): WorkspaceTerm

    /** 이미 없어도 아무 일도 없다. 다른 워크스페이스의 용어는 지우지 않는다. */
    fun deleteByIdAndWorkspaceId(id: String, workspaceId: String)
}
