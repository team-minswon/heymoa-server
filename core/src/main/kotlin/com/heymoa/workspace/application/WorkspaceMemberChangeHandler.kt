package com.heymoa.workspace.application

import com.heymoa.workspace.application.exception.LastWorkspaceAdminException
import com.heymoa.workspace.application.exception.WorkspaceNotFoundException
import com.heymoa.workspace.domain.Workspace
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.stereotype.Component
import org.springframework.transaction.annotation.Propagation
import org.springframework.transaction.annotation.Transactional

@Component
class WorkspaceMemberChangeHandler(
    private val workspaceRepository: WorkspaceRepository,
    private val workspaceMemberRepository: WorkspaceMemberRepository,
) {

    /** 트랜잭션 안에서만 부릅니다(`MANDATORY`). 밖에서 부르면 Spring Data 가 호출마다 트랜잭션을 열어 락이 이 함수가 돌아가기 전에 풀립니다. */
    @Transactional(propagation = Propagation.MANDATORY)
    fun lock(workspaceId: String): Workspace =
        workspaceRepository.findByIdForUpdate(workspaceId) ?: throw WorkspaceNotFoundException()

    fun requireAdminRemains(member: WorkspaceMember) {
        if (member.role != WorkspaceMemberRole.ADMIN) return
        val admins =
            workspaceMemberRepository.countByWorkspaceIdAndRole(member.workspaceId, WorkspaceMemberRole.ADMIN)
        if (admins <= 1) {
            throw LastWorkspaceAdminException()
        }
    }
}
