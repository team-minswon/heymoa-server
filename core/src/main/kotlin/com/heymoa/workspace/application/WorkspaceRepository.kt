package com.heymoa.workspace.application

import com.heymoa.workspace.domain.Workspace

interface WorkspaceRepository {
    fun save(workspace: Workspace): Workspace

    fun findById(id: String): Workspace?

    /** 멤버십 변경을 직렬화하기 위한 비관적 락. 트랜잭션 안에서만 부른다. */
    fun findByIdForUpdate(id: String): Workspace?
}
