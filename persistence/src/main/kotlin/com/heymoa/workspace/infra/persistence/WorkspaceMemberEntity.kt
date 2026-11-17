package com.heymoa.workspace.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.workspace.domain.WorkspaceMember
import com.heymoa.workspace.domain.WorkspaceMemberRole
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.EnumType
import jakarta.persistence.Enumerated
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "workspace_members")
class WorkspaceMemberEntity private constructor(
    @Column(length = 13, nullable = false)
    val workspaceId: String,
    @Column(length = 13, nullable = false)
    val userId: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Enumerated(EnumType.STRING)
    @Column(length = 20, nullable = false)
    var role: WorkspaceMemberRole = WorkspaceMemberRole.MEMBER
        protected set

    @Column(length = WorkspaceMember.MAX_DISPLAY_NAME_LENGTH)
    var displayName: String? = null
        protected set

    fun reflect(member: WorkspaceMember) {
        role = member.role
        displayName = member.displayName
    }

    fun toDomain(): WorkspaceMember = WorkspaceMember.restore(
        id = requireNotNull(id) { "저장되지 않은 멤버 엔티티는 도메인 모델로 옮길 수 없습니다" },
        workspaceId = workspaceId,
        userId = userId,
        role = role,
        displayName = displayName,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(member: WorkspaceMember): WorkspaceMemberEntity =
            WorkspaceMemberEntity(member.workspaceId, member.userId).also { it.reflect(member) }
    }
}
