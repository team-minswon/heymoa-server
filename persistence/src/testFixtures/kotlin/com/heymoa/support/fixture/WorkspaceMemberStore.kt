package com.heymoa.support.fixture

import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import com.heymoa.workspace.infra.persistence.WorkspaceMemberJpaRepository
import org.springframework.stereotype.Component

@Component
class WorkspaceMemberStore(
    private val workspaceMemberRepository: WorkspaceMemberRepository,
    private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository,
) {
    fun save(member: WorkspaceMember): WorkspaceMember = workspaceMemberRepository.save(member)

    fun saveAndFlush(member: WorkspaceMember): WorkspaceMember =
        workspaceMemberRepository.save(member).also { workspaceMemberJpaRepository.flush() }

    fun saveAllAndFlush(members: Iterable<WorkspaceMember>): List<WorkspaceMember> =
        members.map { workspaceMemberRepository.save(it) }.also { workspaceMemberJpaRepository.flush() }

    fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMember? =
        workspaceMemberRepository.findByWorkspaceIdAndUserId(workspaceId, userId)

    fun countByWorkspaceIdAndRole(workspaceId: String, role: WorkspaceMemberRole): Long =
        workspaceMemberRepository.countByWorkspaceIdAndRole(workspaceId, role)

    fun findAll(): List<WorkspaceMember> = workspaceMemberJpaRepository.findAll().map { it.toDomain() }

    fun count(): Long = workspaceMemberJpaRepository.count()

    fun delete(member: WorkspaceMember) = workspaceMemberRepository.delete(member)

    fun deleteAll(members: Iterable<WorkspaceMember>) = members.forEach(::delete)

    fun deleteAll() = workspaceMemberJpaRepository.deleteAll()
}
