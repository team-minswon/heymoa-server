package com.heymoa.workspace.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.workspace.domain.WorkspaceGuest
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

@Entity
@Table(name = "workspace_guests")
class WorkspaceGuestEntity private constructor(
    @Column(length = 13, nullable = false, updatable = false)
    val workspaceId: String,
) : AuditableJpaEntity() {
    @Id
    @Tsid
    @Column(length = 13, nullable = false, updatable = false)
    val id: String? = null

    @Column(length = WorkspaceGuest.MAX_DISPLAY_NAME_LENGTH, nullable = false)
    var displayName: String = ""
        protected set

    fun reflect(guest: WorkspaceGuest) {
        displayName = guest.displayName
    }

    fun toDomain(): WorkspaceGuest = WorkspaceGuest.restore(
        id = requireNotNull(id) { "저장되지 않은 임시 참여자 엔티티는 도메인 모델로 옮길 수 없습니다" },
        workspaceId = workspaceId,
        displayName = displayName,
        createdAt = createdAt,
        updatedAt = updatedAt,
    )

    companion object {
        fun from(guest: WorkspaceGuest): WorkspaceGuestEntity =
            WorkspaceGuestEntity(guest.workspaceId).also { it.reflect(guest) }
    }
}
