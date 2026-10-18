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

/** 워크스페이스 멤버십의 JPA 매핑이다. 규칙은 도메인 모델 [WorkspaceMember] 가 갖고, 여기는 열과 id 부여만 안다. */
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

    /** 도메인 모델에서 바뀔 수 있는 값(역할·표시 이름)만 옮긴다. [workspaceId]·[userId] 는 처음 저장할 때만 쓰인다. */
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
