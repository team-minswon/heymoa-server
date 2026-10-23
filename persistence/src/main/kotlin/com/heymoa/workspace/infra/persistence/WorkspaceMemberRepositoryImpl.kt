package com.heymoa.workspace.infra.persistence

import com.heymoa.workspace.application.WorkspaceMemberRepository
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import org.springframework.data.repository.findByIdOrNull
import org.springframework.stereotype.Repository

@Repository
class WorkspaceMemberRepositoryImpl(private val workspaceMemberJpaRepository: WorkspaceMemberJpaRepository) :
    WorkspaceMemberRepository {
    /** id 가 없으면 새 행이고, 있으면 저장된 행을 읽어 바뀐 값을 반영한다. 반환값은 id 와 감사 시각이 채워진 모델이다. */
    override fun save(workspaceMember: WorkspaceMember): WorkspaceMember {
        val entity = workspaceMember.id
            ?.let { id -> requireNotNull(workspaceMemberJpaRepository.findByIdOrNull(id)) { "멤버가 없습니다: id=$id" } }
            ?.also { it.reflect(workspaceMember) }
            ?: WorkspaceMemberEntity.from(workspaceMember)
        return workspaceMemberJpaRepository.save(entity).toDomain()
    }

    override fun findByWorkspaceIdAndUserId(workspaceId: String, userId: String): WorkspaceMember? =
        workspaceMemberJpaRepository.findByWorkspaceIdAndUserId(workspaceId, userId)?.toDomain()

    override fun findByWorkspaceIdAndUserIdForShare(workspaceId: String, userId: String): WorkspaceMember? =
        workspaceMemberJpaRepository.findByWorkspaceIdAndUserIdForShare(workspaceId, userId)?.toDomain()

    override fun findMemberUserIds(workspaceId: String, userIds: Collection<String>): Set<String> =
        if (userIds.isEmpty()) emptySet() else workspaceMemberJpaRepository.findUserIds(workspaceId, userIds).toSet()

    override fun delete(workspaceMember: WorkspaceMember) {
        workspaceMember.id?.let(workspaceMemberJpaRepository::deleteById)
    }

    override fun findAllByWorkspaceId(workspaceId: String): List<WorkspaceMember> =
        workspaceMemberJpaRepository.findAllByWorkspaceIdOrderByCreatedAtAscIdAsc(workspaceId).map { it.toDomain() }

    override fun flush() = workspaceMemberJpaRepository.flush()

    override fun countByWorkspaceIdAndRole(workspaceId: String, role: WorkspaceMemberRole): Long =
        workspaceMemberJpaRepository.countByWorkspaceIdAndRole(workspaceId, role)

    override fun findFirstUserIdByRole(workspaceId: String, role: WorkspaceMemberRole): String? =
        workspaceMemberJpaRepository.findFirstByWorkspaceIdAndRoleOrderByCreatedAtAscIdAsc(workspaceId, role)?.userId
}
