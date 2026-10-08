package com.heymoa.workspace.infra.persistence

import com.heymoa.common.infra.persistence.AuditableJpaEntity
import com.heymoa.workspace.domain.WorkspaceGuest
import io.hypersistence.utils.hibernate.id.Tsid
import jakarta.persistence.Column
import jakarta.persistence.Entity
import jakarta.persistence.Id
import jakarta.persistence.Table

/** 임시 참여자의 JPA 매핑이다. 규칙은 도메인 모델 [WorkspaceGuest] 가 갖고, 여기는 열과 id 부여만 안다. */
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

    /** 도메인 모델에서 바뀔 수 있는 값만 옮긴다. [workspaceId] 는 처음 저장할 때만 쓰인다. */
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
