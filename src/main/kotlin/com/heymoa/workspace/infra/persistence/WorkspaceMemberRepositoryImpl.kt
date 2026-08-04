package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.stereotype.Repository

@Repository
class WorkspaceMemberRepositoryImpl(private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository) :
    WorkspaceMemberRepository {
    override fun save(workspaceMember: WorkspaceMember): WorkspaceMember =
        workspaceMemberJpaRepository.save(workspaceMember)

    override fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMember? =
        workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(workspaceId, userId)

    override fun delete(workspaceMember: WorkspaceMember) = workspaceMemberJpaRepository.delete(workspaceMember)

    override fun countByWorkspaceIdAndRole(workspaceId: String, role: WorkspaceMemberRole): Long =
        workspaceMemberJpaRepository.countByWorkspaceIdAndRole(workspaceId, role)

    override fun findOldestOtherMembership(userId: String, excludedWorkspaceId: String): WorkspaceMember? =
        workspaceMemberJpaRepository.findFirstByUserIdAndWorkspaceIdNotOrderByCreatedAtAscIdAsc(
            userId,
            excludedWorkspaceId,
        )
}
